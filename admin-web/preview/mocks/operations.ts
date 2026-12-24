import { createScheduledTasks } from './scheduledTasks';
import { MockFailure, record, advance, pageOf, type DemoRequest, type Fields } from './runtime';

const now = () => new Date().toISOString();

function job(
  tenantId: string,
  jobId: string,
  jobType: string,
  bizType: string,
  bizId: string,
  status: string,
  createdAt: string
) {
  const failed = status === 'FAILED';
  const running = status === 'RUNNING';
  const done = status === 'SUCCEEDED';
  return {
    jobId,
    jobType,
    bizType,
    bizId,
    tenantId,
    executionScope: 'APP',
    sourceAppId: '10',
    status,
    createdAt,
    updatedAt: createdAt,
    startedAt: createdAt,
    triggerMode: 'MANUAL',
    priority: 1,
    canRetry: failed,
    canCancel: running,
    attempts: failed ? 3 : 1,
    maxAttempts: 3,
    versionNo: '1',
    progressPercent: done ? 100 : failed ? 0 : 35,
    payload: { bizType, bizId },
    resultPayload: {} as Fields,
    lastError: failed ? '等待资源超时' : undefined,
    steps: [
      { stepName: '接收任务', status: 'SUCCEEDED' },
      { stepName: '执行任务', status: done || failed || running ? status : 'PENDING' }
    ]
  };
}

const tools = [
  ['files.read', '读取文件', 'fileCode', '文件编码'],
  ['files.list', '列出目录', 'directory', '目录路径'],
  ['browser.open', '打开页面', 'url', '页面地址'],
  ['browser.snapshot', '页面快照', 'pageId', '页面标识']
].map(([name, title, parameter, description]) => ({
  name,
  title,
  description: '按授权范围' + title,
  permissionCode: 'mcp:' + name.replace('.', ':'),
  authenticationMethods: ['BEARER', 'API_KEY'],
  inputSchema: { type: 'object', properties: { [parameter]: { type: 'string', description } }, required: [parameter] },
  outputSchema: { type: 'object', properties: { result: { type: name === 'files.list' ? 'array' : 'string' } } }
}));

function makeServer(id: string, code: string, settings: Fields) {
  return {
    id,
    code,
    name: String(settings.name),
    enabled: Boolean(settings.enabled),
    version: '1',
    updatedAt: now(),
    description: String(settings.description ?? ''),
    toolNames: settings.toolNames as string[],
    endpointPath: '/api/v1/mcp/servers/' + encodeURIComponent(code)
  };
}

function makeProfile(id: string, body: Fields) {
  return {
    id,
    profileCode: String(body.profileCode),
    profileName: String(body.profileName),
    baseUrl: String(body.baseUrl),
    allowedPathPatterns: body.allowedPathPatterns ?? ['/*'],
    allowedMethods: body.allowedMethods ?? ['POST'],
    allowedHeaderNames: body.allowedHeaderNames ?? ['Content-Type'],
    allowPrivateNetwork: body.allowPrivateNetwork ?? false,
    authType: body.authType ?? 'NONE',
    timeoutSeconds: String(body.timeoutSeconds ?? 20),
    credentialId: body.credentialId,
    tlsCredentialId: body.tlsCredentialId,
    oauthConnectionId: body.oauthConnectionId,
    scopes: body.scopes,
    audience: body.audience,
    authOptions: body.authOptions,
    enabled: true,
    versionNo: '1',
    createdAt: now(),
    updatedAt: now()
  };
}

export function createOperationsDemo(tenantId = '101') {
  let sequence = 8000;
  const jobs = Array.from({ length: 26 }, (_, i) => {
    const [jobType, bizType, status] = [
      ['notification.delivery', 'message', 'RUNNING'],
      ['report.snapshot', 'report', 'SUCCEEDED'],
      ['file.parse', 'file', 'FAILED']
    ][i % 3];
    if (i === 0) return job(tenantId, '1001', jobType, 'notification-delivery', '5102', 'SUCCEEDED', now());
    return job(
      tenantId,
      String(1001 + i),
      jobType,
      bizType,
      String(2001 + i),
      status,
      new Date(Date.now() - i * 3600000).toISOString()
    );
  });
  const todos: Fields[] = ['审核租户初始化配置', '确认报表发布版本', '核对文件解析结果', '复核通知配置'].map(
    (title, index) => ({
      id: String(201 + index),
      title,
      summary: '请在当前租户下' + title,
      status: ['OPEN', 'OPEN', 'DONE', 'CANCELLED'][index],
      priority: index === 0 ? 'HIGH' : 'NORMAL',
      assigneeType: 'USER',
      assigneeId: '1001',
      bizType: ['tenant', 'report', 'file', 'message'][index],
      bizId: String(3001 + index),
      openedAt: now(),
      ...(index < 2
        ? {}
        : { readAt: now(), closedAt: now(), closeReason: 'MANUAL', closedByType: 'SYS_USER', closedById: '1001' })
    })
  );
  const servers = [
    makeServer('1', 'filesystem', { name: '文件服务', enabled: true, toolNames: ['files.read', 'files.list'] }),
    makeServer('2', 'browser', { name: '浏览器服务', enabled: false, toolNames: ['browser.open', 'browser.snapshot'] })
  ];
  const profiles = [
    makeProfile('1', {
      profileName: 'Billing API',
      profileCode: 'billing-api',
      baseUrl: 'https://billing.example.com'
    }),
    {
      ...makeProfile('2', {
        profileName: 'Notification API',
        profileCode: 'notification-api',
        baseUrl: 'https://notify.example.com',
        allowedMethods: ['GET', 'POST'],
        timeoutSeconds: 15
      }),
      enabled: false
    }
  ];
  const submitted = new Map<string, string>();

  function tasks({ path, method, body, params }: DemoRequest) {
    const [, , id, action] = path.split('/');
    if (path === '/async-jobs' && method === 'GET') {
      const from = params.get('createdFrom');
      const to = params.get('createdTo');
      return pageOf(
        jobs.filter(
          (item) =>
            (['jobType', 'bizType', 'bizId', 'status'] as const).every(
              (key) => !params.get(key) || params.get(key) === item[key]
            ) &&
            (!from || Date.parse(item.createdAt) >= Date.parse(from)) &&
            (!to || Date.parse(item.createdAt) <= Date.parse(to))
        ),
        params
      );
    }
    if (path.startsWith('/async-jobs/')) {
      const item = record(jobs, (row) => row.jobId === id);
      if (method === 'GET' && !action) return item;
      if (method !== 'POST') return undefined;
      if (action === 'retry' && item.canRetry) {
        Object.assign(item, {
          status: 'RUNNING',
          canCancel: true,
          canRetry: false,
          attempts: 1,
          progressPercent: 10,
          lastError: undefined,
          startedAt: now()
        });
      } else if (action === 'cancel' && item.canCancel) {
        Object.assign(item, {
          status: 'CANCELLED',
          canCancel: false,
          cancellationRequestedAt: now(),
          finishedAt: now()
        });
      } else throw new MockFailure('任务状态已变更', 409);
      item.steps[1].status = action === 'cancel' ? 'FAILED' : 'RUNNING';
      item.versionNo = String(Number(item.versionNo) + 1);
      item.updatedAt = now();
      return item;
    }
    if (path === '/todos' && method === 'GET')
      return pageOf(
        todos.filter((item) => item.status === params.get('status')),
        params
      );
    if (path.startsWith('/todos/')) {
      const item = record(todos, (row) => row.id === id);
      if (method === 'GET' && !action) return item;
      if (method !== 'POST') return undefined;
      if (action === 'read') item.readAt ??= now();
      else if (item.status === 'OPEN' && (action === 'done' || action === 'cancel')) {
        Object.assign(item, {
          status: action === 'done' ? 'DONE' : 'CANCELLED',
          readAt: item.readAt ?? now(),
          closedAt: now(),
          closeReason: 'MANUAL',
          closedByType: 'SYS_USER',
          closedById: '1001'
        });
      } else throw new MockFailure('待办已处理', 409);
      return item;
    }
    if (path === '/mcp-servers/tools' && method === 'GET') return tools;
    if (path === '/mcp-servers') {
      if (method === 'GET') {
        const name = params.get('toolName');
        return pageOf(
          servers.filter((item) => !name || item.toolNames.includes(name)),
          params
        );
      }
      if (method !== 'POST') return undefined;
      if (servers.some((row) => row.code === body.code)) throw new MockFailure('Server 标识已存在');
      const item = makeServer(String(++sequence), String(body.code), body);
      servers.unshift(item);
      return item;
    }
    if (path.startsWith('/mcp-servers/')) {
      const item = record(servers, (row) => row.id === id);
      if (method === 'PUT') {
        const version = advance(item.version, body.version);
        Object.assign(item, makeServer(id, item.code, body), { version });
        return item;
      }
      if (method === 'DELETE') {
        advance(item.version, params.get('version'));
        if (item.enabled) throw new MockFailure('请先停用 Server');
        servers.splice(servers.indexOf(item), 1);
        return null;
      }
    }
    if (path === '/http-endpoint-profiles') {
      if (method === 'GET') {
        const keyword = params.get('keyword')?.toLowerCase();
        return pageOf(
          profiles.filter(
            (item) =>
              !keyword || [item.profileCode, item.profileName].some((value) => value.toLowerCase().includes(keyword))
          ),
          params
        );
      }
      if (method !== 'POST') return undefined;
      if (profiles.some((row) => row.profileCode === body.profileCode)) throw new MockFailure('端点编码已存在');
      const item = makeProfile(String(++sequence), body);
      profiles.unshift(item);
      return item;
    }
    if (path.startsWith('/http-endpoint-profiles/')) {
      const item = record(profiles, (profile) => profile.id === id);
      if (method === 'GET' && !action) return item;
      if (method === 'POST' && action === 'async-invocations') {
        if (!item.enabled) throw new MockFailure('端点已停用');
        const key = id + '/' + body.idempotencyKey;
        const existing = submitted.get(key);
        if (existing) return { jobId: existing };
        const jobId = String(++sequence);
        jobs.unshift(job(tenantId, jobId, 'http.callback', 'http-endpoint-profile', id, 'RUNNING', now()));
        submitted.set(key, jobId);
        return { jobId };
      }
      const versionNo = advance(item.versionNo, body.versionNo);
      if (method === 'POST' && (action === 'activate' || action === 'disable')) {
        Object.assign(item, { enabled: action === 'activate', versionNo, updatedAt: now() });
      } else if (method === 'PUT' && !action) {
        Object.assign(item, makeProfile(id, body), { enabled: item.enabled, createdAt: item.createdAt, versionNo });
      } else return undefined;
      return item;
    }
    return undefined;
  }
  function enqueue(
    jobType: string,
    bizType: string,
    bizId: string,
    resultPayload: Fields = {},
    status = 'SUCCEEDED',
    payload: Fields = {}
  ) {
    const entry = job(tenantId, String(++sequence), jobType, bizType, bizId, status, now());
    Object.assign(entry.payload, payload);
    entry.resultPayload = resultPayload;
    jobs.unshift(entry);
    return entry;
  }
  const schedules = createScheduledTasks((id) => enqueue('scheduled.task', 'schedule', id).jobId);
  return {
    enqueue,
    schedules,
    handle: (request: DemoRequest) =>
      request.path.startsWith('/scheduled-tasks/') ? schedules.handle(request) : tasks(request)
  };
}

export type Enqueue = ReturnType<typeof createOperationsDemo>['enqueue'];
