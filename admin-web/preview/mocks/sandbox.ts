import {
  decodeSandboxBytes,
  encodeSandboxBytes,
  encodeSandboxText
} from '../../../packages/platform-console/src/features/sandbox-management/sandboxOutput';
import { advance, matchesFields, MockFailure, record, type DemoRequest, type Fields } from './runtime';
import type { SandboxConfig } from './sandboxConfig';

const now = () => new Date().toISOString();
const expires = (seconds: unknown) => new Date(Date.now() + Number(seconds) * 1000).toISOString();
function cursorPage(rows: Fields[], params: URLSearchParams, events = false) {
  const first = Number(params.get(events ? 'afterSequence' : 'cursor')) || 0;
  const end = first + (Number(params.get('limit')) || 20);
  return { items: rows.slice(first, end), nextCursor: end < rows.length ? String(end) : undefined };
}

// Each instance has its own virtual workspace. No commands, ports or paths touch the host.
// The preview echoes input locally. The runtime cursor counts retained bytes, not JS characters.
function createProcessOutput(executable: string, limit: number) {
  const bytes = new Uint8Array(limit);
  let size = 0;
  let truncated = false;
  function append(data: Uint8Array) {
    if (data.byteLength > limit - size) truncated = true;
    const part = data.subarray(0, limit - size);
    bytes.set(part, size);
    size += part.byteLength;
  }
  append(new TextEncoder().encode('模拟进程已启动 · ' + executable + '\n'));
  return {
    append,
    read(body: Fields, finished: boolean) {
      const [start, stderr] = String(body.cursor ?? '0:0')
        .split(':')
        .map(Number);
      const budget = Number(body.maxBytes ?? 65536);
      if (!Number.isInteger(start) || start < 0 || start > size || stderr !== 0)
        throw new MockFailure('sandbox output cursor is invalid');
      if (!Number.isInteger(budget) || budget < 1 || budget > 65536)
        throw new MockFailure('sandbox output byte budget must be between 1 and 65536');
      const end = Math.min(size, start + budget);
      return {
        attached: true,
        gap: false,
        truncated,
        stdoutBase64: encodeSandboxBytes(bytes.subarray(start, end)),
        stderrBase64: '',
        eof: finished && end === size,
        nextCursor: end + ':0'
      };
    }
  };
}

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
  pending?: { operation: Fields; target: string; started: number };
  operations: Fields[];
  events: Fields[];
  processes: Fields[];
  results: Map<string, Fields>;
  workspace: ReturnType<typeof createWorkspace>;
};
export function createSandbox(config: SandboxConfig) {
  let sequence = 8500;
  const next = () => String(++sequence);
  const instances: Instance[] = [];
  const outputs = new Map<string, ReturnType<typeof createProcessOutput>>();
  function log(
    sandbox: Instance,
    operationType: string,
    body: Fields,
    operationId = next(),
    payload?: Fields,
    status = 'SUCCEEDED',
    payloadKind = operationType
  ) {
    const { info, operations, results } = sandbox;
    const { sandboxId } = info;
    const action = {
      sandboxId,
      operationType,
      operationId,
      versionNo: '1',
      status,
      idempotencyKey: body.idempotencyKey ?? 'operation-' + operationId,
      origin: { actorType: 'SYS_USER', actorId: '1001', reason: body.reason || '控制台操作' },
      requestDigest: 'preview-' + operationId,
      createdAt: now(),
      updatedAt: now()
    };
    operations.unshift(action);
    if (payload)
      results.set(operationId, {
        payloadKind,
        payload
      });
    event(sandbox, action);
    return action;
  }
  function event({ info, events }: Instance, operation: Fields) {
    const { operationType, operationId, sandboxId } = operation;
    const eventId = next();
    events.push({
      eventId,
      operationId,
      sandboxId,
      sequence: String(events.length + 1),
      providerEventId: 'evt-' + eventId,
      operationType,
      eventDigest: 'preview-' + eventId,
      payloadJson: JSON.stringify({ operationType, status: info.status, operationStatus: operation.status }),
      createdAt: now()
    });
  }
  function change(instance: Instance, status: string) {
    const { info } = instance;
    Object.assign(info, { status, versionNo: String(Number(info.versionNo) + 1), updatedAt: now() });
  }
  function complete(instance: Instance, operation: Fields, status = 'SUCCEEDED') {
    Object.assign(operation, { status, versionNo: String(Number(operation.versionNo) + 1), updatedAt: now() });
    delete operation.safeErrorCode;
    delete operation.safeErrorMessage;
    event(instance, operation);
  }
  function begin(instance: Instance, action: string, status: string, target: string, body: Fields) {
    if (instance.pending) complete(instance, instance.pending.operation, 'CANCELLED');
    change(instance, status);
    const operation = log(instance, 'SANDBOX_' + action, body, next(), undefined, 'PENDING');
    instance.pending = { operation, target, started: Date.now() };
  }
  // Advance on the production page's refresh cadence, including a manual refresh or reopening a drawer.
  function progress(instance: Instance) {
    const { pending, info } = instance;
    if (!pending) return;
    const elapsed = Date.now() - pending.started;
    if (elapsed >= 600 && info.status === 'REQUESTED') {
      change(instance, 'PROVISIONING');
      Object.assign(pending.operation, {
        status: 'IN_FLIGHT',
        versionNo: String(Number(pending.operation.versionNo) + 1),
        updatedAt: now()
      });
      event(instance, pending.operation);
    }
    if (elapsed < 1800) return;
    change(instance, pending.target);
    if (pending.target === 'TERMINATED')
      for (const item of instance.processes) {
        if (item.status === 'RUNNING')
          Object.assign(item, { status: 'CANCELLED', updatedAt: now(), versionNo: String(Number(item.versionNo) + 1) });
      }
    complete(instance, pending.operation);
    delete instance.pending;
  }
  function create(body: Fields, initial = false) {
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
    if (initial) log(instance, 'SANDBOX_CREATE', body);
    else begin(instance, 'CREATE', 'REQUESTED', 'RUNNING', body);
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
    const info = create(initial, true);
    if (index % 3 === 0) {
      info.status = 'TERMINATED';
      log(instances[0], 'SANDBOX_KILL', {});
    }
  }
  // Keep the most recent workspace empty. The next one has a pending result on page two.
  const history = instances[1];
  const unknown = log(history, 'SANDBOX_INSPECT', { reason: '同步实例状态' }, next(), undefined, 'UNKNOWN');
  Object.assign(unknown, { safeErrorCode: 'SANDBOX_ACCEPTANCE_UNKNOWN', safeErrorMessage: '执行服务尚未返回最终状态' });
  for (let i = 0; i < 20; i++) log(history, 'SANDBOX_INSPECT', { reason: '检查实例状态' });

  function processes(sandbox: Instance, id: string, body: Fields) {
    const { processes, info } = sandbox;
    if (!id) {
      const processId = next();
      const { operationId } = log(
        sandbox,
        'PROCESS_START',
        body,
        next(),
        { logicalProcessId: processId, status: 'RUNNING' },
        'SUCCEEDED',
        'PROCESS'
      );
      outputs.set(processId, createProcessOutput(String(body.executable), Number(body.outputBytes ?? 262144)));
      const item = {
        sandboxId: info.sandboxId,
        processId,
        operationId,
        status: 'RUNNING',
        versionNo: '1',
        createdAt: now(),
        updatedAt: now(),
        pty: body.pty === true
      };
      processes.unshift(item);
      return item;
    }
    const item = record(processes, (row) => row.processId === id);
    const output = outputs.get(id)!;
    const type = body.action === 'OUTPUT' ? 'PROCESS_ATTACH' : 'PROCESS_' + body.action;
    const finished = item.status !== 'RUNNING';
    if (body.action === 'OUTPUT')
      return log(
        sandbox,
        type,
        body,
        next(),
        {
          logicalProcessId: id,
          ...output.read(body, finished)
        },
        'SUCCEEDED',
        'PROCESS_ATTACHMENT'
      );
    if (body.action !== 'INSPECT' && (finished || (body.action === 'RESIZE' && !item.pty))) {
      const failure = log(sandbox, type, body, next(), undefined, 'FAILED');
      return Object.assign(
        failure,
        finished
          ? { safeErrorCode: 'SANDBOX_PROCESS_NOT_RUNNING', safeErrorMessage: 'sandbox process is not running' }
          : { safeErrorCode: 'SANDBOX_PROCESS_NOT_PTY', safeErrorMessage: 'sandbox process does not have a PTY' }
      );
    }
    if (body.action === 'RESIZE') Object.assign(item, { columns: body.columns, rows: body.rows });
    if (body.action === 'INPUT') {
      const chunk = decodeSandboxBytes(String(body.inputBase64));
      if (chunk.byteLength > 65536) throw new MockFailure('binary request exceeds the limit');
      output.append(chunk);
    }
    if (body.action === 'KILL' || body.action === 'SIGNAL' || body.action === 'CLOSE_INPUT') {
      Object.assign(item, {
        status: body.action === 'CLOSE_INPUT' ? 'EXITED' : 'CANCELLED',
        exitCode: body.action === 'CLOSE_INPUT' ? 0 : 130,
        updatedAt: now(),
        versionNo: String(Number(item.versionNo) + 1)
      });
    }
    if (body.action === 'INSPECT' || body.action === 'KILL')
      return log(
        sandbox,
        type,
        body,
        next(),
        { logicalProcessId: id, status: item.status, exitCode: item.exitCode },
        'SUCCEEDED',
        'PROCESS'
      );
    return log(sandbox, type, body, next(), {}, 'SUCCEEDED', 'EMPTY');
  }
  return (request: DemoRequest) => {
    const { path, method, params, body } = request;
    if (path.startsWith('/sandbox/config/') || path.startsWith('/metadata-changes/SANDBOX_'))
      return config.handle(request);
    const [, area, id, kind, key, op] = path.split('/');
    if (area !== 'sandboxes') return;
    if (!id && method === 'POST') return create(body);
    if (!id && method === 'GET') {
      instances.forEach(progress);
      return cursorPage(
        instances
          .map((item) => item.info)
          .filter((item) => matchesFields(params, item, ['status', 'providerCode', 'ownerType', 'ownerRef'])),
        params
      );
    }
    const sandbox = record(instances, (item) => item.info.sandboxId === id);
    progress(sandbox);
    const { info, operations, results, events } = sandbox;
    if (kind === 'operations') {
      if (!key) return cursorPage(operations, params);
      const operation = record(operations, (item) => item.operationId === key);
      if (op === 'result') return { operation, result: results.get(key) ?? null };
      if (op === 'reconcile') {
        if (operation.status !== 'UNKNOWN') throw new MockFailure('仅结果待确认的操作可对账', 409);
        advance(String(operation.versionNo), body.expectedVersionNo);
        complete(sandbox, operation);
      }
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
      if (['TERMINATING', 'TERMINATED', 'EXPIRED', 'FAILED'].includes(String(info.status)))
        throw new MockFailure('实例已终止或正在终止', 409);
      const versionNo = advance(String(info.versionNo), body.expectedVersionNo);
      if (action === 'KILL') begin(sandbox, 'KILL', 'TERMINATING', 'TERMINATED', body);
      else if (action === 'PAUSE' && info.status === 'RUNNING') begin(sandbox, action, 'PAUSING', 'PAUSED', body);
      else if (action === 'RESUME' && info.status === 'PAUSED') begin(sandbox, action, 'RESUMING', 'RUNNING', body);
      else if (action === 'RENEW' && !sandbox.pending) {
        Object.assign(info, { versionNo, updatedAt: now(), expiresAt: expires(body.ttlSeconds) });
        log(sandbox, 'SANDBOX_RENEW', body);
      } else throw new MockFailure('实例状态已变化，请刷新详情', 409);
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
