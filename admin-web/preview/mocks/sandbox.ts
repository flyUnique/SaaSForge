import {
  decodeSandboxBytes,
  encodeSandboxText
} from '../../../packages/platform-console/src/features/sandbox-management/sandboxOutput';
import { advance, matchesFields, MockFailure, record, type DemoRequest, type Fields } from './runtime';
import { createSandboxConfig } from './sandboxConfig';

const now = () => new Date().toISOString();
const expires = (seconds: unknown) => new Date(Date.now() + Number(seconds) * 1000).toISOString();
function cursorPage(rows: Fields[], params: URLSearchParams, events = false) {
  const first = Number(params.get(events ? 'afterSequence' : 'cursor')) || 0;
  const end = first + (Number(params.get('limit')) || 20);
  return { items: rows.slice(first, end), nextCursor: end < rows.length ? String(end) : undefined };
}

// Each instance has its own virtual workspace. No commands, ports or paths touch the host.
function createWorkspace() {
  const files = new Map<string, string | null>([['README.txt', encodeSandboxText('沙箱演示工作区\n')]]);
  const leases = new Map<string, Fields>();
  function file(body: Fields): Fields {
    const path =
      String(body.path)
        .replace(/^\.?\//, '')
        .replace(/\/$/, '') || '.';
    const target = String(body.targetPath ?? '').replace(/^\.?\//, '');
    const action = body.action;
    if (action === 'LIST') {
      const prefix = path === '.' ? '' : path + '/';
      return {
        entries: [...files]
          .filter(([name]) => name.startsWith(prefix) && !name.slice(prefix.length).includes('/'))
          .map(([name, data]) => ({ path: name, directory: data === null }))
      };
    }
    if (action === 'WRITE') files.set(path, String(body.bytesBase64));
    if (action === 'MKDIR') files.set(path, null);
    const bytes = files.get(path);
    if (bytes === undefined) throw new MockFailure('此沙箱内不存在该路径');
    if (action === 'READ') {
      if (bytes === null) throw new MockFailure('请选择文件');
      const offset = Number(body.offset ?? 0);
      const binary = atob(bytes),
        chunk = binary.slice(offset, offset + Number(body.maxBytes ?? 65536));
      return { path, offset: String(offset), bytesBase64: btoa(chunk), eof: offset + chunk.length >= binary.length };
    }
    if (action === 'MOVE' || action === 'REMOVE') {
      const all = [...files].filter(([name]) => name === path || name.startsWith(path + '/'));
      if (action === 'REMOVE' && all.length > 1 && !body.recursive) throw new MockFailure('非空目录需要递归删除');
      for (const [name, value] of all) {
        files.delete(name);
        if (action === 'MOVE') files.set(target + name.slice(path.length), value);
      }
    }
    return { path: action === 'MOVE' ? target : path, directory: bytes === null, size: bytes ? atob(bytes).length : 0 };
  }
  function port(body: Fields, operationId: string) {
    if (body.action === 'EXPOSE') {
      const lease = {
        leaseId: operationId,
        port: body.port,
        protocol: body.protocol,
        expiresAt: expires(body.ttlSeconds ?? 600)
      };
      leases.set(operationId, lease);
      return lease;
    }
    const key = String(body.leaseId);
    const lease = leases.get(key);
    if (!lease) throw new MockFailure('租约不存在或已经撤销');
    if (body.action === 'REVOKE') {
      leases.delete(key);
      return { revoked: true };
    }
    if (body.action === 'REQUEST')
      return {
        statusCode: 200,
        headers: { 'content-type': 'application/json' },
        bodyBase64: encodeSandboxText(JSON.stringify({ port: lease.port, path: body.pathWithQuery, mode: 'preview' }))
      };
    return lease;
  }
  return { file, port };
}

type Instance = {
  info: Fields;
  operations: Fields[];
  events: Fields[];
  processes: Fields[];
  results: Map<string, Fields>;
  workspace: ReturnType<typeof createWorkspace>;
};
export function createSandbox() {
  const config = createSandboxConfig();
  let sequence = 8500;
  const next = () => String(++sequence);
  const instances: Instance[] = [];
  function log(sandbox: Instance, operationType: string, body: Fields, operationId = next(), payload?: Fields) {
    const { info, operations, events, results } = sandbox;
    const { sandboxId } = info;
    const action = {
      sandboxId,
      operationType,
      operationId,
      versionNo: '1',
      status: 'SUCCEEDED',
      idempotencyKey: body.idempotencyKey ?? 'operation-' + operationId,
      origin: { actorType: 'SYS_USER', actorId: '1001', reason: body.reason || '控制台操作' },
      requestDigest: 'preview-' + operationId,
      createdAt: now(),
      updatedAt: now()
    };
    operations.unshift(action);
    if (payload)
      results.set(operationId, {
        payloadKind: operationType === 'PROCESS_ATTACH' ? 'PROCESS_ATTACHMENT' : operationType,
        payload
      });
    const eventId = next();
    events.push({
      eventId,
      operationId,
      sandboxId,
      sequence: String(events.length + 1),
      providerEventId: 'evt-' + eventId,
      operationType,
      eventDigest: 'preview-' + eventId,
      payloadJson: JSON.stringify({ operationType, status: info.status }),
      createdAt: now()
    });
    return action;
  }
  function create(body: Fields) {
    const { template, profile, route } = config.configuration(body);
    const info = {
      sandboxId: next(),
      ownerType: 'SYS_USER',
      ownerRef: '1001',
      templateCode: template.code,
      templateVersion: template.version,
      templateDigest: template.digest,
      profileCode: profile.code,
      profileVersion: profile.version,
      profileDigest: profile.digest,
      providerCode: route.providerCode,
      protocolVersion: route.protocolVersion,
      providerRouteDigest: route.routeDigest,
      status: 'RUNNING',
      fencingToken: '1',
      versionNo: '1',
      expiresAt: expires(profile.ttlSeconds),
      createdAt: now(),
      updatedAt: now()
    };
    const instance: Instance = {
      info,
      operations: [],
      events: [],
      processes: [],
      results: new Map(),
      workspace: createWorkspace()
    };
    instances.unshift(instance);
    log(instance, 'SANDBOX_CREATE', body);
    return info;
  }
  const initial = {
    templateCode: 'base',
    templateVersion: 1,
    profileCode: 'standard',
    profileVersion: 1,
    providerRouteCode: 'local',
    providerRouteVersion: 1
  };
  for (let index = 0; index < 21; index++) {
    const info = create(initial);
    if (index % 3 === 0) {
      info.status = 'TERMINATED';
      log(instances[0], 'SANDBOX_KILL', {});
    }
  }
  function processes(sandbox: Instance, id: string, body: Fields) {
    const { processes, info } = sandbox;
    if (!id) {
      const { operationId } = log(sandbox, 'PROCESS_START', body);
      const item = {
        sandboxId: info.sandboxId,
        processId: next(),
        operationId,
        status: 'RUNNING',
        versionNo: '1',
        createdAt: now(),
        updatedAt: now(),
        output: '模拟进程已启动 · ' + body.executable + '\n'
      };
      processes.unshift(item);
      return item;
    }
    const item = record(processes, (row) => row.processId === id);
    if (body.action === 'INPUT') item.output += new TextDecoder().decode(decodeSandboxBytes(String(body.inputBase64)));
    if (body.action === 'KILL' || body.action === 'SIGNAL' || body.action === 'CLOSE_INPUT') {
      Object.assign(item, {
        status: body.action === 'CLOSE_INPUT' ? 'EXITED' : 'CANCELLED',
        exitCode: body.action === 'CLOSE_INPUT' ? 0 : 130,
        updatedAt: now(),
        versionNo: String(Number(item.versionNo) + 1)
      });
    }
    const output = String(item.output);
    const reading = body.action === 'OUTPUT';
    const payload = reading
      ? {
          stdoutBase64: encodeSandboxText(output.slice(Number(body.cursor) || 0)),
          stderrBase64: '',
          eof: item.status !== 'RUNNING',
          nextCursor: String(output.length)
        }
      : { processId: id, status: item.status, exitCode: item.exitCode };
    return log(sandbox, reading ? 'PROCESS_ATTACH' : 'PROCESS_' + body.action, body, next(), payload);
  }
  return (request: DemoRequest) => {
    const { path, method, params, body } = request;
    if (path.startsWith('/sandbox/config/') || path.startsWith('/metadata-changes/SANDBOX_'))
      return config.handle(request);
    const [, area, id, kind, key, op] = path.split('/');
    if (area !== 'sandboxes') return;
    if (!id && method === 'POST') return create(body);
    if (!id && method === 'GET')
      return cursorPage(
        instances
          .map((item) => item.info)
          .filter((item) => matchesFields(params, item, ['status', 'providerCode', 'ownerType', 'ownerRef'])),
        params
      );
    const sandbox = record(instances, (item) => item.info.sandboxId === id);
    const { info, operations, events, results } = sandbox;
    if (kind === 'operations') {
      if (!key) return cursorPage(operations, params);
      const operation = record(operations, (item) => item.operationId === key);
      if (op === 'result') return { operation, result: results.get(key) ?? null };
      if (op === 'reconcile')
        Object.assign(operation, {
          status: 'SUCCEEDED',
          updatedAt: now(),
          versionNo: advance(String(operation.versionNo), body.expectedVersionNo)
        });
      return operation;
    }
    if (method === 'GET') {
      if (!kind) return info;
      if (kind === 'processes') return cursorPage(sandbox.processes, params);
      if (kind === 'events') return cursorPage(events, params, true);
      return;
    }
    if (method !== 'POST') return;
    if (kind === 'lifecycle' || kind === 'terminate') {
      const action = kind === 'terminate' ? 'KILL' : body.action;
      if (info.status === 'TERMINATED') throw new MockFailure('实例已终止');
      const versionNo = advance(String(info.versionNo), body.expectedVersionNo);
      if (action === 'RENEW') info.expiresAt = expires(body.ttlSeconds);
      if (action === 'PAUSE') info.status = 'PAUSED';
      if (action === 'RESUME') info.status = 'RUNNING';
      if (action === 'KILL') {
        info.status = 'TERMINATED';
        sandbox.processes.forEach((item) => {
          if (item.status === 'RUNNING') item.status = 'CANCELLED';
        });
      }
      Object.assign(info, { versionNo, updatedAt: now() });
      log(sandbox, 'SANDBOX_' + action, body);
      return info;
    }
    if (info.status !== 'RUNNING') throw new MockFailure('仅运行中的沙箱可操作');
    if (kind === 'processes') return processes(sandbox, key, body);
    if (kind === 'files' || kind === 'ports') {
      const operationId = next();
      const payload = kind === 'files' ? sandbox.workspace.file(body) : sandbox.workspace.port(body, operationId);
      return log(sandbox, (kind === 'files' ? 'FILE_' : 'PORT_') + body.action, body, operationId, payload);
    }
  };
}
