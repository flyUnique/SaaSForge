export type SandboxInstanceStatus =
  | 'REQUESTED'
  | 'PROVISIONING'
  | 'RUNNING'
  | 'PAUSING'
  | 'PAUSED'
  | 'RESUMING'
  | 'ROTATING'
  | 'TERMINATING'
  | 'TERMINATED'
  | 'EXPIRED'
  | 'FAILED';

export type SandboxProcessStatus =
  | 'QUEUED'
  | 'STARTING'
  | 'RUNNING'
  | 'EXITED'
  | 'FAILED'
  | 'CANCELLED'
  | 'TIMED_OUT'
  | 'UNKNOWN';

export type SandboxOperationStatus =
  | 'PENDING'
  | 'IN_FLIGHT'
  | 'ACCEPTED'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'CANCELLED'
  | 'UNKNOWN';

export type SandboxOperationType =
  | 'SANDBOX_CREATE'
  | 'SANDBOX_INSPECT'
  | 'SANDBOX_CONNECT'
  | 'SANDBOX_RENEW'
  | 'SANDBOX_PAUSE'
  | 'SANDBOX_RESUME'
  | 'SANDBOX_KILL'
  | 'SANDBOX_LIST'
  | 'PROCESS_START'
  | 'PROCESS_INSPECT'
  | 'PROCESS_ATTACH'
  | 'PROCESS_INPUT'
  | 'PROCESS_CLOSE_INPUT'
  | 'PROCESS_SIGNAL'
  | 'PROCESS_RESIZE'
  | 'PROCESS_WAIT'
  | 'PROCESS_LIST'
  | 'PROCESS_KILL'
  | 'FILE_STAT'
  | 'FILE_READ'
  | 'FILE_WRITE'
  | 'FILE_LIST'
  | 'FILE_MKDIR'
  | 'FILE_MOVE'
  | 'FILE_REMOVE'
  | 'FILE_WATCH'
  | 'PORT_EXPOSE'
  | 'PORT_RESOLVE'
  | 'PORT_REVOKE'
  | 'PORT_REQUEST'
  | 'SNAPSHOT_CREATE'
  | 'SNAPSHOT_RESTORE'
  | 'USAGE_READ';

export type CursorPage<T> = {
  items: T[];
  nextCursor?: string;
};

export type SandboxInstance = {
  id: string;
  sandboxId: string;
  ownerType: string;
  ownerRef: string;
  templateCode: string;
  templateVersion: number;
  templateDigest: string;
  profileCode: string;
  profileVersion: number;
  profileDigest: string;
  providerCode: string;
  protocolVersion: string;
  providerRouteDigest: string;
  status: SandboxInstanceStatus;
  fencingToken: string;
  versionNo: string;
  expiresAt: string;
  providerSessionExpiresAt?: string;
  createdAt: string;
  updatedAt: string;
};

export type SandboxProcess = {
  id: string;
  processId: string;
  sandboxId: string;
  operationId: string;
  status: SandboxProcessStatus;
  exitCode?: number;
  versionNo: string;
  createdAt: string;
  updatedAt: string;
};

export type SandboxEvent = {
  id: string;
  eventId: string;
  sandboxId: string;
  operationId: string;
  sequence: string;
  providerEventId: string;
  operationType: SandboxOperationType;
  eventDigest: string;
  payloadJson: string;
  createdAt: string;
};

export type SandboxOperation = {
  origin?: {
    actorType: string;
    actorId?: string;
    executionReference?: string;
    reason: string;
  };
  versionNo: string;
  id: string;
  operationId: string;
  sandboxId: string;
  operationType: SandboxOperationType;
  status: SandboxOperationStatus;
  idempotencyKey: string;
  requestDigest: string;
  safeErrorCode?: string;
  safeErrorMessage?: string;
  errorCategory?: string;
  retryableBeforeAccept?: boolean;
  createdAt: string;
  updatedAt: string;
};
