import { optionalInternalId as parseOptionalId } from './strictValues';
import type {
  AuditLogRecord,
  AuditOutcome,
  AuditPayloadPersistencePolicy,
  AuditPayloadSensitivity
} from '../../entities/audit/types';
import { requestJson } from './httpClient';
import { setOptionalTextParam } from './queryParams';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';

export type ListAuditLogsQuery = PageQuery & {
  action?: string;
  resourceType?: string;
  resourceId?: string;
  traceId?: string;
  occurredFrom?: string;
  occurredTo?: string;
};

const outcomes = ['SUCCESS', 'FAILURE'] as const;
const payloadSensitivities = ['PUBLIC', 'INTERNAL', 'SENSITIVE_MASKED', 'SECRET_REF'] as const;
const payloadPersistencePolicies = ['NONE', 'SUMMARY_ONLY', 'MASKED', 'FULL_INTERNAL'] as const;

export async function listAuditLogs(query: ListAuditLogsQuery): Promise<PageResult<AuditLogRecord>> {
  const params = toPageQuerySearchParams(query);
  setOptionalTextParam(params, 'action', query.action);
  setOptionalTextParam(params, 'resourceType', query.resourceType);
  setOptionalTextParam(params, 'resourceId', query.resourceId);
  setOptionalTextParam(params, 'traceId', query.traceId);
  setOptionalTextParam(params, 'occurredFrom', query.occurredFrom);
  setOptionalTextParam(params, 'occurredTo', query.occurredTo);

  return parsePageResult(
    await requestJson<unknown>(`/audit/logs?${params.toString()}`),
    parseAuditLogRecord
  );
}

type RawAuditLogRecord = {
  [K in keyof AuditLogRecord]?: unknown;
};

function parseAuditLogRecord(value: unknown): AuditLogRecord {
  if (!value || typeof value !== 'object') {
    throw new Error('Invalid audit log');
  }
  const raw = value as RawAuditLogRecord;
  const eventId = parseString(raw.eventId);

  return {
    id: eventId,
    eventId,
    eventType: parseString(raw.eventType),
    schemaVersion: parseInteger(raw.schemaVersion),
    actorType: parseString(raw.actorType),
    actorId: parseOptionalId(raw.actorId),
    actorName: parseOptionalString(raw.actorName),
    action: parseString(raw.action),
    resourceType: parseString(raw.resourceType),
    resourceId: parseOptionalString(raw.resourceId),
    resourceCode: parseOptionalString(raw.resourceCode),
    outcome: parseEnum<AuditOutcome>(raw.outcome, outcomes),
    failureReason: parseOptionalString(raw.failureReason),
    occurredAt: parseString(raw.occurredAt),
    traceId: parseOptionalString(raw.traceId),
    payloadSensitivity: parseEnum<AuditPayloadSensitivity>(raw.payloadSensitivity, payloadSensitivities),
    payloadPersistencePolicy: parseEnum<AuditPayloadPersistencePolicy>(
      raw.payloadPersistencePolicy,
      payloadPersistencePolicies
    ),
    payload: parseOptionalString(raw.payload),
    createdAt: parseOptionalString(raw.createdAt)
  };
}

function parseString(value: unknown) {
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error('Invalid audit log');
  }
  return value;
}

function parseOptionalString(value: unknown) {
  if (value == null || value === '') {
    return undefined;
  }
  if (typeof value !== 'string') {
    throw new Error('Invalid audit log');
  }
  return value;
}


function parseInteger(value: unknown) {
  const parsedValue = typeof value === 'number' ? value : Number.NaN;

  if (!Number.isInteger(parsedValue) || !Number.isSafeInteger(parsedValue)) {
    throw new Error('Invalid audit log');
  }
  return parsedValue;
}

function parseEnum<T extends string>(value: unknown, candidates: readonly T[]) {
  if (typeof value !== 'string' || !candidates.includes(value as T)) {
    throw new Error('Invalid audit log');
  }
  return value as T;
}
