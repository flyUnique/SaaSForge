import { internalId as validateInternalId } from './strictValues';
import { internalId as id, versionString } from './strictValues';
import type {
  CursorPage,
  SandboxEvent,
  SandboxInstance,
  SandboxInstanceStatus,
  SandboxOperation,
  SandboxOperationStatus,
  SandboxOperationType,
  SandboxProcess,
  SandboxProcessStatus
} from '../../entities/sandbox/types';
import { requestJson } from './httpClient';
import { setOptionalTextParam } from './queryParams';

export type ListSandboxesQuery = {
  status?: SandboxInstanceStatus;
  providerCode?: string;
  ownerType?: string;
  ownerRef?: string;
  cursor?: string;
  limit?: number;
};

export type ListSandboxEventsQuery = {
  afterSequence?: string;
  limit?: number;
};

export type TerminateSandboxRequest = {
  expectedVersionNo: string;
  reason?: string;
  idempotencyKey?: string;
};

export type ReconcileSandboxOperationRequest = {
  expectedVersionNo: string;
};

export type CreateSandboxRequest = {
  templateCode: string;
  templateVersion: number;
  profileCode: string;
  profileVersion: number;
  providerRouteCode: string;
  providerRouteVersion: number;
  idempotencyKey: string;
};
export type SandboxLifecycleRequest = {
  action: 'PAUSE' | 'RESUME' | 'RENEW';
  expectedVersionNo: string;
  idempotencyKey: string;
  ttlSeconds?: string;
};
export type SandboxProcessStartRequest = {
  executable: string;
  args: string[];
  cwd: string;
  pty: boolean;
  timeoutSeconds: string;
  outputBytes: string;
  memoryMib: string;
  cpuCount: number;
  idempotencyKey: string;
};
export type SandboxProcessActionRequest = {
  action:
    | 'OUTPUT'
    | 'INPUT'
    | 'CLOSE_INPUT'
    | 'SIGNAL'
    | 'RESIZE'
    | 'KILL'
    | 'INSPECT';
  idempotencyKey: string;
  cursor?: string;
  maxBytes?: number;
  inputBase64?: string;
  inputOffset?: string;
  pty?: boolean;
  columns?: number;
  rows?: number;
  signal?: string;
};
export type SandboxFileActionRequest = {
  action: 'LIST' | 'STAT' | 'READ' | 'WRITE' | 'MKDIR' | 'MOVE' | 'REMOVE';
  idempotencyKey: string;
  path: string;
  targetPath?: string;
  recursive?: boolean;
  offset?: string;
  maxBytes?: number;
  bytesBase64?: string;
  finalChunk?: boolean;
  finalDigest?: string;
};
export type SandboxPortActionRequest = {
  action: 'EXPOSE' | 'RESOLVE' | 'REVOKE' | 'REQUEST';
  idempotencyKey: string;
  leaseId?: string;
  port?: number;
  protocol?: 'http' | 'https';
  ttlSeconds?: string;
  method?: string;
  pathWithQuery?: string;
  headers?: Record<string, string>;
  bodyBase64?: string;
  maxResponseBytes?: number;
};
export type SandboxOperationResult = {
  operation: SandboxOperation;
  result: { payloadKind: string; payload: Record<string, unknown> } | null;
};

export async function createSandbox(
  request: CreateSandboxRequest
): Promise<SandboxInstance> {
  return parseSandboxInstance(
    await requestJson<unknown>('/sandboxes', {
      method: 'POST',
      body: JSON.stringify(request)
    })
  );
}
export async function sandboxLifecycleAction(
  id: string,
  request: SandboxLifecycleRequest
): Promise<SandboxInstance> {
  return parseSandboxInstance(
    await requestJson<unknown>(`${sandboxPath(id)}/lifecycle`, {
      method: 'POST',
      body: JSON.stringify(request)
    })
  );
}
export async function startSandboxProcess(
  id: string,
  request: SandboxProcessStartRequest
): Promise<SandboxProcess> {
  return parseSandboxProcess(
    await requestJson<unknown>(`${sandboxPath(id)}/processes`, {
      method: 'POST',
      body: JSON.stringify(request)
    })
  );
}
export function sandboxProcessAction(
  id: string,
  processId: string,
  request: SandboxProcessActionRequest
): Promise<SandboxOperation> {
  return submitSandboxAction(
    `${sandboxPath(id)}/processes/${encodeURIComponent(validateInternalId(processId))}/actions`,
    request
  );
}
export function sandboxFileAction(
  id: string,
  request: SandboxFileActionRequest
): Promise<SandboxOperation> {
  return submitSandboxAction(`${sandboxPath(id)}/files/actions`, request);
}
export function sandboxPortAction(
  id: string,
  request: SandboxPortActionRequest
): Promise<SandboxOperation> {
  return submitSandboxAction(`${sandboxPath(id)}/ports/actions`, request);
}
async function submitSandboxAction(
  path: string,
  request: object
): Promise<SandboxOperation> {
  return parseSandboxOperation(
    await requestJson<unknown>(path, {
      method: 'POST',
      body: JSON.stringify(request)
    })
  );
}
export async function getSandboxOperationResult(
  id: string,
  operationId: string
): Promise<SandboxOperationResult> {
  const raw = object(
    await requestJson<unknown>(
      `${sandboxPath(id)}/operations/${encodeURIComponent(validateInternalId(operationId))}/result`
    ),
    '操作结果响应无效'
  );
  const result = raw.result == null ? null : object(raw.result, '操作结果无效');
  return {
    operation: parseSandboxOperation(raw.operation),
    result: result
      ? {
          payloadKind: text(result.payloadKind, '结果类型无效'),
          payload: object(result.payload, '结果内容无效')
        }
      : null
  };
}

const sandboxStatuses = [
  'REQUESTED',
  'PROVISIONING',
  'RUNNING',
  'PAUSING',
  'PAUSED',
  'RESUMING',
  'ROTATING',
  'TERMINATING',
  'TERMINATED',
  'EXPIRED',
  'FAILED'
] as const;
const processStatuses = [
  'QUEUED',
  'STARTING',
  'RUNNING',
  'EXITED',
  'FAILED',
  'CANCELLED',
  'TIMED_OUT',
  'UNKNOWN'
] as const;
const operationStatuses = [
  'PENDING',
  'IN_FLIGHT',
  'ACCEPTED',
  'SUCCEEDED',
  'FAILED',
  'CANCELLED',
  'UNKNOWN'
] as const;
const operationTypes = [
  'SANDBOX_CREATE',
  'SANDBOX_INSPECT',
  'SANDBOX_CONNECT',
  'SANDBOX_RENEW',
  'SANDBOX_PAUSE',
  'SANDBOX_RESUME',
  'SANDBOX_KILL',
  'SANDBOX_LIST',
  'PROCESS_START',
  'PROCESS_INSPECT',
  'PROCESS_ATTACH',
  'PROCESS_INPUT',
  'PROCESS_CLOSE_INPUT',
  'PROCESS_SIGNAL',
  'PROCESS_RESIZE',
  'PROCESS_WAIT',
  'PROCESS_LIST',
  'PROCESS_KILL',
  'FILE_STAT',
  'FILE_READ',
  'FILE_WRITE',
  'FILE_LIST',
  'FILE_MKDIR',
  'FILE_MOVE',
  'FILE_REMOVE',
  'FILE_WATCH',
  'PORT_EXPOSE',
  'PORT_RESOLVE',
  'PORT_REVOKE',
  'PORT_REQUEST',
  'SNAPSHOT_CREATE',
  'SNAPSHOT_RESTORE',
  'USAGE_READ'
] as const;

export async function listSandboxes(
  query: ListSandboxesQuery = {}
): Promise<CursorPage<SandboxInstance>> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'status', query.status);
  setOptionalTextParam(params, 'providerCode', query.providerCode);
  setOptionalTextParam(params, 'ownerType', query.ownerType);
  setOptionalTextParam(params, 'ownerRef', query.ownerRef);
  setOptionalTextParam(params, 'cursor', query.cursor);
  params.set('limit', String(query.limit ?? 20));
  return parseCursorPage(
    await requestJson<unknown>(`/sandboxes?${params}`),
    parseSandboxInstance
  );
}

export async function getSandbox(sandboxId: string): Promise<SandboxInstance> {
  return parseSandboxInstance(
    await requestJson<unknown>(sandboxPath(sandboxId))
  );
}

export async function getSandboxOperation(
  sandboxId: string,
  operationId: string
): Promise<SandboxOperation> {
  return parseSandboxOperation(
    await requestJson<unknown>(
      `${sandboxPath(sandboxId)}/operations/${encodeURIComponent(validateInternalId(operationId))}`
    )
  );
}

export type SandboxCursorQuery = { cursor?: string; limit?: number };

export async function listSandboxOperations(
  sandboxId: string,
  query: SandboxCursorQuery = {}
): Promise<CursorPage<SandboxOperation>> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'cursor', query.cursor);
  params.set('limit', String(query.limit ?? 20));
  return parseCursorPage(
    await requestJson<unknown>(
      `${sandboxPath(sandboxId)}/operations?${params}`
    ),
    parseSandboxOperation
  );
}

export async function listSandboxProcesses(
  sandboxId: string,
  query: SandboxCursorQuery | number = {}
): Promise<CursorPage<SandboxProcess>> {
  const params = new URLSearchParams();
  const pagination = typeof query === 'number' ? { limit: query } : query;
  setOptionalTextParam(params, 'cursor', pagination.cursor);
  params.set('limit', String(pagination.limit ?? 20));
  return parseCursorPage(
    await requestJson<unknown>(`${sandboxPath(sandboxId)}/processes?${params}`),
    parseSandboxProcess
  );
}

export async function listSandboxEvents(
  sandboxId: string,
  query: ListSandboxEventsQuery = {}
): Promise<CursorPage<SandboxEvent>> {
  const params = new URLSearchParams();
  setOptionalTextParam(params, 'afterSequence', query.afterSequence);
  params.set('limit', String(query.limit ?? 20));
  return parseCursorPage(
    await requestJson<unknown>(`${sandboxPath(sandboxId)}/events?${params}`),
    parseSandboxEvent
  );
}

export async function terminateSandbox(
  sandboxId: string,
  request: TerminateSandboxRequest
): Promise<SandboxInstance> {
  return parseSandboxInstance(
    await requestJson<unknown>(`${sandboxPath(sandboxId)}/terminate`, {
      method: 'POST',
      body: JSON.stringify(request)
    })
  );
}

export async function reconcileSandboxOperation(
  sandboxId: string,
  operationId: string,
  request: ReconcileSandboxOperationRequest
): Promise<SandboxOperation> {
  return parseSandboxOperation(
    await requestJson<unknown>(
      `${sandboxPath(sandboxId)}/operations/${encodeURIComponent(validateInternalId(operationId))}/reconcile`,
      {
        method: 'POST',
        body: JSON.stringify(request)
      }
    )
  );
}

function sandboxPath(sandboxId: string) {
  return `/sandboxes/${encodeURIComponent(validateInternalId(sandboxId))}`;
}

function parseCursorPage<T>(
  value: unknown,
  parseItem: (item: unknown) => T
): CursorPage<T> {
  const raw = object(value, 'Invalid sandbox page');
  if (!Array.isArray(raw.items)) {
    throw new Error('Invalid sandbox page');
  }
  return {
    items: raw.items.map(parseItem),
    nextCursor: optionalText(raw.nextCursor)
  };
}

function parseSandboxInstance(value: unknown): SandboxInstance {
  const raw = object(value, 'Invalid sandbox instance');
  const sandboxId = id(raw.sandboxId, 'Invalid sandbox id');
  return {
    id: sandboxId,
    sandboxId,
    ownerType: text(raw.ownerType, 'Invalid sandbox owner type'),
    ownerRef: text(raw.ownerRef, 'Invalid sandbox owner reference'),
    templateCode: text(raw.templateCode, 'Invalid sandbox template code'),
    templateVersion: integer(
      raw.templateVersion,
      'Invalid sandbox template version'
    ),
    templateDigest: text(raw.templateDigest, 'Invalid sandbox template digest'),
    profileCode: text(raw.profileCode, 'Invalid sandbox profile code'),
    profileVersion: integer(
      raw.profileVersion,
      'Invalid sandbox profile version'
    ),
    profileDigest: text(raw.profileDigest, 'Invalid sandbox profile digest'),
    providerCode: text(raw.providerCode, 'Invalid sandbox provider code'),
    protocolVersion: text(
      raw.protocolVersion,
      'Invalid sandbox protocol version'
    ),
    providerRouteDigest: text(
      raw.providerRouteDigest,
      'Invalid sandbox provider route digest'
    ),
    status: enumValue<SandboxInstanceStatus>(
      raw.status,
      sandboxStatuses,
      'Invalid sandbox status'
    ),
    fencingToken: versionString(raw.fencingToken, 'Invalid sandbox fencing token'),
    versionNo: versionString(raw.versionNo, 'Invalid sandbox version'),
    expiresAt: text(raw.expiresAt, 'Invalid sandbox expiry time'),
    providerSessionExpiresAt: optionalText(raw.providerSessionExpiresAt),
    createdAt: text(raw.createdAt, 'Invalid sandbox created time'),
    updatedAt: text(raw.updatedAt, 'Invalid sandbox updated time')
  };
}

function parseSandboxProcess(value: unknown): SandboxProcess {
  const raw = object(value, 'Invalid sandbox process');
  const processId = id(raw.processId, 'Invalid sandbox process id');
  return {
    id: processId,
    processId,
    sandboxId: id(raw.sandboxId, 'Invalid sandbox id'),
    operationId: id(raw.operationId, 'Invalid sandbox operation id'),
    status: enumValue<SandboxProcessStatus>(
      raw.status,
      processStatuses,
      'Invalid sandbox process status'
    ),
    exitCode: optionalInteger(
      raw.exitCode,
      'Invalid sandbox process exit code'
    ),
    versionNo: versionString(raw.versionNo, 'Invalid sandbox process version'),
    createdAt: text(raw.createdAt, 'Invalid sandbox process created time'),
    updatedAt: text(raw.updatedAt, 'Invalid sandbox process updated time')
  };
}

function parseSandboxEvent(value: unknown): SandboxEvent {
  const raw = object(value, 'Invalid sandbox event');
  const eventId = id(raw.eventId, 'Invalid sandbox event id');
  return {
    id: eventId,
    eventId,
    sandboxId: id(raw.sandboxId, 'Invalid sandbox id'),
    operationId: id(raw.operationId, 'Invalid sandbox operation id'),
    sequence: versionString(raw.sequence, 'Invalid sandbox event sequence'),
    providerEventId: text(
      raw.providerEventId,
      'Invalid sandbox provider event id'
    ),
    operationType: enumValue<SandboxOperationType>(
      raw.operationType,
      operationTypes,
      'Invalid sandbox operation type'
    ),
    eventDigest: text(raw.eventDigest, 'Invalid sandbox event digest'),
    payloadJson: text(raw.payloadJson, 'Invalid sandbox event payload'),
    createdAt: text(raw.createdAt, 'Invalid sandbox event created time')
  };
}

function parseSandboxOperation(value: unknown): SandboxOperation {
  const raw = object(value, 'Invalid sandbox operation');
  const operationId = id(raw.operationId, 'Invalid sandbox operation id');
  const origin =
    raw.origin == null
      ? undefined
      : object(raw.origin, 'Invalid sandbox operation origin');
  return {
    origin: origin
      ? {
          actorType: text(
            origin.actorType,
            'Invalid sandbox operation actor type'
          ),
          actorId:
            origin.actorId == null
              ? undefined
              : id(origin.actorId, 'Invalid sandbox operation actor id'),
          executionReference: optionalText(origin.executionReference),
          reason: text(origin.reason, 'Invalid sandbox operation reason')
        }
      : undefined,
    versionNo: versionString(raw.versionNo, 'Invalid sandbox operation version'),
    id: operationId,
    operationId,
    sandboxId: id(raw.sandboxId, 'Invalid sandbox id'),
    operationType: enumValue<SandboxOperationType>(
      raw.operationType,
      operationTypes,
      'Invalid sandbox operation type'
    ),
    status: enumValue<SandboxOperationStatus>(
      raw.status,
      operationStatuses,
      'Invalid sandbox operation status'
    ),
    idempotencyKey: text(raw.idempotencyKey, 'Invalid sandbox idempotency key'),
    requestDigest: text(raw.requestDigest, 'Invalid sandbox request digest'),
    safeErrorCode: optionalText(raw.safeErrorCode),
    safeErrorMessage: optionalText(raw.safeErrorMessage),
    errorCategory: optionalText(raw.errorCategory),
    retryableBeforeAccept:
      typeof raw.retryableBeforeAccept === 'boolean'
        ? raw.retryableBeforeAccept
        : undefined,
    createdAt: text(raw.createdAt, 'Invalid sandbox operation created time'),
    updatedAt: text(raw.updatedAt, 'Invalid sandbox operation updated time')
  };
}

function object(value: unknown, message: string): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(message);
  }
  return value as Record<string, unknown>;
}

function text(value: unknown, message: string) {
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error(message);
  }
  return value;
}

function optionalText(value: unknown) {
  if (value == null || value === '') {
    return undefined;
  }
  if (typeof value !== 'string') {
    throw new Error('Invalid sandbox optional text');
  }
  return value;
}



function integer(value: unknown, message: string) {
  const parsed = typeof value === 'number' ? value : Number.NaN;
  if (!Number.isInteger(parsed) || !Number.isSafeInteger(parsed)) {
    throw new Error(message);
  }
  return parsed;
}

function optionalInteger(value: unknown, message: string) {
  if (value == null) {
    return undefined;
  }
  return integer(value, message);
}

function enumValue<T extends string>(
  value: unknown,
  candidates: readonly T[],
  message: string
) {
  if (typeof value !== 'string' || !candidates.includes(value as T)) {
    throw new Error(message);
  }
  return value as T;
}
