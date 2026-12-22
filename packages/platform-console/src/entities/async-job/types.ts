import type { ExecutionContext } from '../../shared/types/executionScope';

export type AsyncJobStatus =
  | 'PENDING'
  | 'RUNNING'
  | 'WAITING_RETRY'
  | 'WAITING_INPUT'
  | 'WAITING_CALLBACK'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'CANCELLED'
  | 'TIMEOUT';

export type AsyncJobTriggerMode = 'THREAD' | 'MQ' | 'SCHEDULED' | 'MANUAL';

export type AsyncJobStepStatus = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED';

export type AsyncJobStep = {
  resultPayload: Record<string, unknown>;
  stepName: string;
  status: AsyncJobStepStatus;
  errorMessage?: string;
};

type AsyncJobListFields = ExecutionContext & {
  id: string;
  tenantId: string;
  jobId: string;
  jobType: string;
  bizType?: string;
  bizId?: string;
  maxAttempts: number;
  status: AsyncJobStatus;
  attempts: number;
  progressPercent: number;
  progressDescription?: string;
  lastError?: string;
  nextRunAt?: string;
  cancellationRequestedAt?: string;
  createdAt: string;
  updatedAt: string;
  versionNo: string;
};

export const jobReadOnlyReasons = ['PLATFORM', 'DEDICATED', 'PERMISSION', 'CANCELLATION_REQUESTED', 'FINISHED'] as const;

export type AsyncJobSummary = AsyncJobListFields & {
  canRetry: boolean;
  canCancel: boolean;
  readOnlyReason?: typeof jobReadOnlyReasons[number];
};

export type AsyncJobRecord = AsyncJobListFields & {
  payload: Record<string, unknown>;
  idempotencyKey?: string;
  triggerMode: AsyncJobTriggerMode;
  priority: number;
  retryAttempts?: number;
  resultPayload: Record<string, unknown>;
  timeoutAt?: string;
  startedAt?: string;
  finishedAt?: string;
  steps: AsyncJobStep[];
};
