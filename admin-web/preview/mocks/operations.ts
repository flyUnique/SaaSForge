import { createAsyncJobs } from './asyncJobs';
import { createScheduledTasks } from './scheduledTasks';
import { MockFailure, record, pageOf, type DemoRequest, type Fields } from './runtime';

const now = () => new Date().toISOString();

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
  return String(BigInt(current) + 1n);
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
  const {
    enqueue,
    enqueueForApp,
    enqueuePlatform,
    advance,
    handle: handleJob
  } = createAsyncJobs(tenantId, appId, () => String(++sequence));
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
  function tasks(request: DemoRequest) {
    const { path, method, body, params } = request;
    const [, , id, action] = path.split('/');
    if (path === '/async-jobs' || path.startsWith('/async-jobs/')) return handleJob(request);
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
  const schedules = createScheduledTasks(enqueue);
  return {
    enqueue,
    enqueueForApp,
    enqueuePlatform,
    advance,
    schedules,
    listOwnOpenTodos(limit: number) {
      const open = todos.filter((item) => item.status === 'OPEN');
      const items = open
        .slice(0, limit)
        .map(({ id, title, summary, priority, assigneeType, bizType, bizId, openedAt, readAt }) => ({
          id,
          title,
          summary,
          priority,
          assigneeType,
          bizType,
          bizId,
          openedAt,
          read: readAt != null
        }));
      return { status: 'OPEN', count: open.length, returnedCount: items.length, items };
    },
    handle: tasks
  };
}

export type Enqueue = ReturnType<typeof createAsyncJobs>['enqueue'];
export type EnqueueForApp = ReturnType<typeof createAsyncJobs>['enqueueForApp'];
