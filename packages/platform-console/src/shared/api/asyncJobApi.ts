import { internalId as id, versionString, booleanValue } from './strictValues';
import { jobReadOnlyReasons } from '../../entities/async-job/types';
import type { AsyncJobRecord, AsyncJobSummary, AsyncJobStatus, AsyncJobStepStatus, AsyncJobTriggerMode } from '../../entities/async-job/types';
import { requestJson } from './httpClient';
import { setOptionalTextParam } from './queryParams';
import { parseExecutionContext } from './executionContext';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';

export type ListAsyncJobsQuery = PageQuery & {
  jobType?: string;
  bizType?: string;
  bizId?: string;
  status?: AsyncJobStatus;
  createdFrom?: string;
  createdTo?: string;
};

const jobStatuses = [
  'PENDING',
  'RUNNING',
  'WAITING_RETRY',
  'WAITING_INPUT',
  'WAITING_CALLBACK',
  'SUCCEEDED',
  'FAILED',
  'CANCELLED',
  'TIMEOUT'
] as const;
const triggerModes = ['THREAD', 'MQ', 'SCHEDULED', 'MANUAL'] as const;
const stepStatuses = ['PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED'] as const;

export async function listAsyncJobs(query: ListAsyncJobsQuery): Promise<PageResult<AsyncJobSummary>> {
  const params = toPageQuerySearchParams(query);
  setOptionalTextParam(params, 'jobType', query.jobType);
  setOptionalTextParam(params, 'bizType', query.bizType);
  setOptionalTextParam(params, 'bizId', query.bizId);
  setOptionalTextParam(params, 'status', query.status);
  setOptionalTextParam(params, 'createdFrom', query.createdFrom);
  setOptionalTextParam(params, 'createdTo', query.createdTo);
  return parsePageResult(await requestJson<unknown>(`/async-jobs?${params}`), parseAsyncJobSummary);
}

export async function getAsyncJob(jobId: string): Promise<AsyncJobRecord> {
  return parseAsyncJobRecord(await requestJson<unknown>(asyncJobPath(jobId)));
}

export async function retryAsyncJob(jobId: string): Promise<AsyncJobRecord> {
  return parseAsyncJobRecord(await requestJson<unknown>(`${asyncJobPath(jobId)}/retry`, {
    method: 'POST'
  }));
}

export async function cancelAsyncJob(jobId: string): Promise<AsyncJobRecord> {
  return parseAsyncJobRecord(await requestJson<unknown>(`${asyncJobPath(jobId)}/cancel`, {
    method: 'POST'
  }));
}

function asyncJobPath(jobId: string) {
  return `/async-jobs/${encodeURIComponent(id(jobId))}`;
}

function parseListFields(raw: Record<string, unknown>) {
  const jobId = id(raw.jobId);
  return {
    ...parseExecutionContext(raw),
    id: jobId,
    tenantId: id(raw.tenantId),
    jobId,
    jobType: text(raw.jobType),
    bizType: optionalText(raw.bizType),
    bizId: optionalText(raw.bizId),
    maxAttempts: integer(raw.maxAttempts),
    status: enumValue<AsyncJobStatus>(raw.status, jobStatuses),
    attempts: integer(raw.attempts),
    progressPercent: integer(raw.progressPercent),
    progressDescription: optionalText(raw.progressDescription),
    lastError: optionalText(raw.lastError),
    nextRunAt: optionalText(raw.nextRunAt),
    cancellationRequestedAt: optionalText(raw.cancellationRequestedAt),
    createdAt: text(raw.createdAt),
    updatedAt: text(raw.updatedAt),
    versionNo: versionString(raw.versionNo),
  };
}

function parseAsyncJobSummary(value: unknown): AsyncJobSummary {
  const raw = object(value);
  return {
    ...parseListFields(raw),
    canRetry: booleanValue(raw.canRetry),
    canCancel: booleanValue(raw.canCancel),
    readOnlyReason: raw.readOnlyReason == null ? undefined : enumValue(raw.readOnlyReason, jobReadOnlyReasons)
  };
}

function parseAsyncJobRecord(value: unknown): AsyncJobRecord {
  const raw = object(value);
  return {
    ...parseListFields(raw),
    payload: optionalObject(raw.payload),
    idempotencyKey: optionalText(raw.idempotencyKey),
    triggerMode: enumValue<AsyncJobTriggerMode>(raw.triggerMode, triggerModes),
    priority: integer(raw.priority),
    retryAttempts: raw.retryAttempts == null ? undefined : integer(raw.retryAttempts),
    resultPayload: optionalObject(raw.resultPayload),
    timeoutAt: optionalText(raw.timeoutAt),
    startedAt: optionalText(raw.startedAt),
    finishedAt: optionalText(raw.finishedAt),
    steps: array(raw.steps).map(parseStep)
  };
}

function parseStep(value: unknown) {
  const raw = object(value);
  return {
    stepName: text(raw.stepName),
    status: enumValue<AsyncJobStepStatus>(raw.status, stepStatuses),
    resultPayload: optionalObject(raw.resultPayload),
    errorMessage: optionalText(raw.errorMessage)
  };
}

function object(value: unknown) {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid async job');
  }
  return value as Record<string, unknown>;
}

function array(value: unknown) {
  if (value == null) {
    return [];
  }
  if (!Array.isArray(value)) {
    throw new Error('Invalid async job');
  }
  return value;
}

function optionalObject(value: unknown): Record<string, unknown> {
  if (value == null) {
    return {};
  }
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('Invalid async job');
  }
  return value as Record<string, unknown>;
}

function text(value: unknown) {
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error('Invalid async job');
  }
  return value;
}

function optionalText(value: unknown) {
  if (value == null || value === '') {
    return undefined;
  }
  if (typeof value !== 'string') {
    throw new Error('Invalid async job');
  }
  return value;
}



function integer(value: unknown) {
  const parsed = typeof value === 'number' ? value : Number.NaN;
  if (!Number.isInteger(parsed) || !Number.isSafeInteger(parsed)) {
    throw new Error('Invalid async job');
  }
  return parsed;
}

function enumValue<T extends string>(value: unknown, candidates: readonly T[]) {
  if (typeof value !== 'string' || !candidates.includes(value as T)) {
    throw new Error('Invalid async job');
  }
  return value as T;
}
