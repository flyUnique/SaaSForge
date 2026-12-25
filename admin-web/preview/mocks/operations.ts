import { createScheduledTasks } from './scheduledTasks';
import { MockFailure, record, pageOf, type DemoRequest, type Fields } from './runtime';

const now = () => new Date().toISOString();

function job(
  tenantId: string,
  sourceAppId: string,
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
    sourceAppId,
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

function nextServerVersion(current: string, expected: unknown) {
  if (current !== expected) throw new MockFailure('Server 已被其他操作更新', 409, 'MCP_SERVER_VERSION_CONFLICT');
  return String(Number(current) + 1);
}

function makeServer(id: string, code: string, settings: Fields) {
  return {
    id,
    code,
    name: String(settings.name),
    enabled: Boolean(settings.enabled),
    version: '0',
    updatedAt: now(),
    description: String(settings.description ?? ''),
    toolNames: [...(settings.toolNames as string[])].sort(),
    endpointPath: '/api/v1/mcp/' + encodeURIComponent(code)
  };
}

export function createOperationsDemo(tenantId: string, appId: string) {
  let sequence = 8000;
  const jobs = Array.from({ length: 26 }, (_, i) => {
    const [jobType, bizType, status] = [
      ['notification.delivery', 'message', 'RUNNING'],
      ['report.snapshot', 'report', 'SUCCEEDED'],
      ['file.parse', 'file', 'FAILED']
    ][i % 3];
    if (i === 0) {
      const unknown = job(
        tenantId,
        appId,
        '1001',
        'notification.send-delivery',
        'message_delivery',
        '5102',
        'FAILED',
        new Date(Date.now() - 3600000).toISOString()
      );
      Object.assign(unknown, {
        canRetry: false,
        attempts: 1,
        triggerMode: 'THREAD',
        lastError: 'NOTIFICATION_HTTP_UNKNOWN',
        payload: { deliveryId: '5102' }
      });
      return unknown;
    }
    return job(
      tenantId,
      appId,
      String(1001 + i),
      jobType,
      bizType,
      String(2001 + i),
      status,
      new Date(Date.now() - i * 3600000).toISOString()
    );
  });
  const opened = Date.now();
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
      openedAt: new Date(opened - index * 60000).toISOString(),
      ...(index < 2
        ? {}
        : { readAt: now(), closedAt: now(), closeReason: 'MANUAL', closedByType: 'SYS_USER', closedById: '1001' })
    })
  );
  const servers = [
    makeServer('1', 'filesystem', { name: '文件服务', enabled: true, toolNames: ['files.read', 'files.list'] }),
    makeServer('2', 'browser', { name: '浏览器服务', enabled: false, toolNames: ['browser.open', 'browser.snapshot'] })
  ];
  if (tenantId === '102') {
    for (let batch = 1; batch <= 19; batch++) {
      todos.push({
        id: String(204 + batch),
        title: '复查第 ' + batch + ' 批同步结果',
        summary: '请核对目录同步后的人员与部门变更',
        status: 'OPEN',
        priority: 'NORMAL',
        assigneeType: 'USER',
        assigneeId: '1001',
        bizType: 'user_sync',
        bizId: String(3100 + batch),
        openedAt: new Date(opened - batch * 3600000).toISOString()
      });
      const code = String(batch).padStart(2, '0');
      servers.push(
        makeServer(String(100 + batch), 'workspace-' + code, {
          name: '工作区 ' + code,
          enabled: false,
          toolNames: ['files.list']
        })
      );
    }
  }
  function tasks({ path, method, body, params }: DemoRequest) {
    const [, , id, action] = path.split('/');
    if (path === '/async-jobs' && method === 'GET') {
      const from = params.get('createdFrom');
      const to = params.get('createdTo');
      return pageOf(
        jobs.filter(
          (item) =>
            item.sourceAppId === appId &&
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
      const item = record(jobs, (row) => row.jobId === id && row.sourceAppId === appId);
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
      else if (action === 'done' || action === 'cancel') {
        // Closing a task is idempotent and does not mark it as read.
        if (item.status !== 'OPEN') return item;
        Object.assign(item, {
          status: action === 'done' ? 'DONE' : 'CANCELLED',
          closedAt: now(),
          closeReason: 'MANUAL',
          closedByType: 'SYS_USER',
          closedById: '1001'
        });
      } else return undefined;
      return item;
    }
    if (path === '/mcp-servers/tools' && method === 'GET') return tools;
    if (path === '/mcp-servers') {
      if (method === 'GET') {
        const name = params.get('toolName');
        return pageOf(
          servers
            .filter((item) => !name || item.toolNames.includes(name))
            .sort((a, b) => (a.code < b.code ? -1 : a.code > b.code ? 1 : 0)),
          params
        );
      }
      if (method !== 'POST') return undefined;
      if (servers.some((row) => row.code === body.code))
        throw new MockFailure('Server 标识已存在', 409, 'MCP_SERVER_CODE_IN_USE');
      const item = makeServer(String(++sequence), String(body.code), body);
      servers.unshift(item);
      return item;
    }
    if (path.startsWith('/mcp-servers/')) {
      const item = record(servers, (row) => row.id === id);
      if (method === 'PUT') {
        const version = nextServerVersion(item.version, body.version);
        Object.assign(item, makeServer(id, item.code, body), { version });
        return item;
      }
      if (method === 'DELETE') {
        nextServerVersion(item.version, params.get('version'));
        if (item.enabled) throw new MockFailure('请先停用 Server', 409, 'MCP_SERVER_ENABLED');
        servers.splice(servers.indexOf(item), 1);
        return null;
      }
    }
    return undefined;
  }
  function enqueueForApp(
    targetAppId: string,
    jobType: string,
    bizType: string,
    bizId: string,
    resultPayload: Fields = {},
    status = 'SUCCEEDED',
    payload: Fields = {}
  ) {
    const entry = job(tenantId, targetAppId, String(++sequence), jobType, bizType, bizId, status, now());
    Object.assign(entry.payload, payload);
    entry.resultPayload = resultPayload;
    jobs.unshift(entry);
    return entry;
  }
  const enqueue = enqueueForApp.bind(undefined, appId);
  const schedules = createScheduledTasks((id) => enqueue('scheduled.task', 'schedule', id).jobId);
  return {
    enqueue,
    enqueueForApp,
    schedules,
    handle: tasks
  };
}

export type Enqueue = ReturnType<typeof createOperationsDemo>['enqueue'];
export type EnqueueForApp = ReturnType<typeof createOperationsDemo>['enqueueForApp'];
