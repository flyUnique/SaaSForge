import { internalId as validateInternalId } from './strictValues';
import { internalId as id, optionalInternalId as optionalId, longNumber } from './strictValues';
import type { AiInvocation, AiInvocationAttempt, AiInvocationDebug, AiInvocationStatus, AiInvocationType } from '../../entities/ai/types';
import { requestJson } from './httpClient';
import { setOptionalTextParam } from './queryParams';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';

const invocationTypes: AiInvocationType[] = ['STRUCTURED_USE_CASE', 'AGENT_MODEL_TURN'];
const invocationStatuses: AiInvocationStatus[] = ['PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED'];

export type AiInvocationQuery = PageQuery & {
  invocationType?: AiInvocationType;
  status?: AiInvocationStatus;
  providerCode?: string;
  modelName?: string;
  bizType?: string;
  bizId?: string;
  createdFrom?: string;
  createdTo?: string;
};

export async function listAiInvocations(query: AiInvocationQuery, signal?: AbortSignal): Promise<PageResult<AiInvocation>> {
  const params = toPageQuerySearchParams(query);
  setOptionalTextParam(params, 'invocationType', query.invocationType);
  setOptionalTextParam(params, 'status', query.status);
  setOptionalTextParam(params, 'providerCode', query.providerCode);
  setOptionalTextParam(params, 'modelName', query.modelName);
  setOptionalTextParam(params, 'bizType', query.bizType);
  setOptionalTextParam(params, 'bizId', query.bizId);
  setOptionalTextParam(params, 'createdFrom', query.createdFrom);
  setOptionalTextParam(params, 'createdTo', query.createdTo);
  return parsePageResult(await requestJson<unknown>(`/ai/invocations?${params.toString()}`,
    { signal, cache: 'no-store' }), parseAiInvocation);
}

export async function getAiInvocationDebug(invocationId: string, signal?: AbortSignal): Promise<AiInvocationDebug> {
  const raw = object(await requestJson<unknown>(
    `/ai/invocations/${encodeURIComponent(validateInternalId(invocationId))}/debug`, { signal, cache: 'no-store' }
  ), 'Invalid AI invocation debug detail');
  const invocation = parseAiInvocation(raw.invocation);
  if (invocation.invocationId !== invocationId) throw new Error('调试记录与当前模型调用不一致');
  return {
    invocation,
    contextSnapshotPayload: optionalText(raw.contextSnapshotPayload),
    attempts: Array.isArray(raw.attempts) ? raw.attempts.map(parseAiInvocationAttempt) : []
  };
}

export async function getAiInvocation(invocationId: string): Promise<AiInvocation> {
  return parseAiInvocation(await requestJson<unknown>(`/ai/invocations/${encodeURIComponent(validateInternalId(invocationId))}`));
}

function parseAiInvocation(value: unknown): AiInvocation {
  const raw = object(value, 'Invalid AI invocation');
  return {
    invocationId: id(raw.invocationId, 'Invalid AI invocation id'),
    invocationType: enumValue(raw.invocationType, invocationTypes, 'Invalid AI invocation type'),
    useCaseCode: optionalText(raw.useCaseCode),
    bizType: optionalText(raw.bizType),
    bizId: optionalText(raw.bizId),
    templateVersion: optionalNumber(raw.templateVersion),
    providerCode: text(raw.providerCode, 'Invalid AI provider code'),
    modelName: text(raw.modelName, 'Invalid AI model name'),
    asyncJobId: optionalId(raw.asyncJobId),
    providerRequestId: optionalText(raw.providerRequestId),
    providerErrorCode: optionalText(raw.providerErrorCode),
    resultSummaryPayload: optionalText(raw.resultSummaryPayload) ?? '{}',
    result: optionalText(raw.result),
    request: optionalText(raw.request),
    requestStatus: raw.requestStatus == null ? undefined : enumValue(raw.requestStatus,
      ['AVAILABLE', 'REDACTED', 'EXPIRED', 'UNAVAILABLE'] as const, 'Invalid AI request status'),
    status: enumValue(raw.status, invocationStatuses, 'Invalid AI invocation status'),
    attemptCount: number(raw.attemptCount, 'Invalid AI invocation attempt count'),
    leaseExpiresAt: optionalText(raw.leaseExpiresAt),
    nextAttemptAt: optionalText(raw.nextAttemptAt),
    lastAttemptAt: optionalText(raw.lastAttemptAt),
    retentionExpiresAt: optionalText(raw.retentionExpiresAt),
    createdAt: text(raw.createdAt, 'Invalid AI invocation createdAt'),
    completedAt: optionalText(raw.completedAt),
    updatedAt: optionalText(raw.updatedAt)
  };
}

function parseAiInvocationAttempt(value: unknown): AiInvocationAttempt {
  const raw = object(value, 'Invalid AI invocation attempt');
  const statuses: AiInvocationAttempt['status'][] = ['RUNNING', 'SUCCEEDED', 'RETRYABLE_FAILED', 'FAILED', 'OUTCOME_UNKNOWN'];
  return {
    attemptId: id(raw.attemptId, 'Invalid AI invocation attempt id'),
    attemptNo: number(raw.attemptNo, 'Invalid AI invocation attempt number'),
    status: enumValue(raw.status, statuses, 'Invalid AI invocation attempt status'),
    providerRequestId: optionalText(raw.providerRequestId),
    safeErrorCode: optionalText(raw.safeErrorCode),
    summaryPayload: optionalText(raw.summaryPayload) ?? '{}',
    startedAt: text(raw.startedAt, 'Invalid AI invocation attempt startedAt'),
    finishedAt: optionalText(raw.finishedAt),
    durationMillis: raw.durationMillis == null ? undefined : longNumber(raw.durationMillis)
  };
}

type RawRecord = Record<string, unknown>;

function object(value: unknown, message: string): RawRecord {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(message);
  }
  return value as RawRecord;
}

function enumValue<T extends string>(value: unknown, candidates: readonly T[], message: string): T {
  const normalized = text(value, message);
  if (!candidates.includes(normalized as T)) {
    throw new Error(message);
  }
  return normalized as T;
}





function text(value: unknown, message: string): string {
  if (typeof value !== 'string' || !value.trim()) {
    throw new Error(message);
  }
  return value.trim();
}

function optionalText(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value.trim() : undefined;
}

function optionalNumber(value: unknown): number | undefined {
  if (value === null || value === undefined) {
    return undefined;
  }
  return number(value, 'Invalid AI invocation number');
}

function number(value: unknown, message: string): number {
  const parsed = typeof value === 'number' ? value : Number.NaN;
  if (!Number.isSafeInteger(parsed) || parsed < 0) {
    throw new Error(message);
  }
  return parsed;
}
