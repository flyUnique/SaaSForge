import { internalId as validateInternalId } from './strictValues';
import { internalId as id, optionalInternalId as optionalId, versionString, longNumber } from './strictValues';
import type {
  ScheduledTaskDefinition,
  ScheduledTaskDefinitionScope,
  ScheduledTaskClusterPolicy,
  ScheduledTaskExecutionMode,
  ScheduledTaskExternalSyncStatus,
  ScheduledTaskKind,
  ScheduledTaskSchedule,
  ScheduledTaskSchedulePayload,
  ScheduledTaskScheduleStatus,
  ScheduledTaskSchedulerType,
  ScheduledTaskTriggerRecord,
  ScheduledTaskTriggerStatus,
  ScheduledTaskTriggerType
} from '../../entities/scheduled-task/types';
import { requestJson } from './httpClient';
import { setOptionalTextParam } from './queryParams';
import { parseExecutionContext } from './executionContext';
import { metadataScopeField } from './metadataScopeContract';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';

export type ListScheduledTaskSchedulesQuery = PageQuery & {
  keyword?: string;
  enabled?: boolean;
  schedulerType?: ScheduledTaskSchedulerType;
  definitionCode?: string;
};

export type ListScheduledTaskTriggersQuery = PageQuery & {
  scheduleId?: string;
  status?: ScheduledTaskTriggerStatus;
};


const schedulerTypes = ['SPRING', 'ELASTIC_JOB'] as const;
const clusterPolicies = ['SINGLETON', 'BROADCAST'] as const;
const executionModes = ['ASYNC_JOB', 'DIRECT'] as const;
const taskKinds = ['CODE', 'HTTP_CALLBACK'] as const;
const triggerTypes = ['CRON', 'FIXED_DELAY', 'FIXED_RATE', 'MANUAL'] as const;
const scheduleStatuses = ['ENABLED', 'DISABLED'] as const;
const externalSyncStatuses = ['NOT_SYNCED', 'SYNCED', 'FAILED', 'DISABLED'] as const;
const triggerStatuses = ['RUNNING', 'SUCCEEDED', 'FAILED', 'SKIPPED'] as const;

export async function listScheduledTaskDefinitions(): Promise<ScheduledTaskDefinition[]> {
  return array(await requestJson<unknown>('/scheduled-tasks/definitions')).map(parseDefinition);
}

export async function updateScheduledTaskDefinitionScope(
  definitionId: string, metadataScope: ScheduledTaskDefinitionScope, versionNo: string
): Promise<ScheduledTaskDefinition> {
  return parseDefinition(await requestJson<unknown>(`${definitionPath(definitionId)}/scope`, {
    method: 'PUT',
    body: JSON.stringify({ metadataScope, versionNo })
  }));
}

export async function activateScheduledTaskDefinition(definitionId: string): Promise<ScheduledTaskDefinition> {
  return parseDefinition(await requestJson<unknown>(`${definitionPath(definitionId)}/activate`, {
    method: 'POST'
  }));
}

export async function disableScheduledTaskDefinition(definitionId: string): Promise<ScheduledTaskDefinition> {
  return parseDefinition(await requestJson<unknown>(`${definitionPath(definitionId)}/disable`, {
    method: 'POST'
  }));
}

export async function listScheduledTaskSchedules(
  query: ListScheduledTaskSchedulesQuery,
  signal?: AbortSignal
): Promise<PageResult<ScheduledTaskSchedule>> {
  const params = toPageQuerySearchParams(query);
  setOptionalTextParam(params, 'keyword', query.keyword);
  setOptionalTextParam(params, 'enabled', query.enabled == null ? undefined : String(query.enabled));
  setOptionalTextParam(params, 'schedulerType', query.schedulerType);
  setOptionalTextParam(params, 'definitionCode', query.definitionCode);
  return parsePageResult(
    await requestJson<unknown>(`/scheduled-tasks/schedules?${params}`, { signal }),
    parseSchedule
  );
}

export async function createScheduledTaskSchedule(
  payload: ScheduledTaskSchedulePayload
): Promise<ScheduledTaskSchedule> {
  return parseSchedule(await requestJson<unknown>('/scheduled-tasks/schedules', {
    method: 'POST',
    body: JSON.stringify(payload)
  }));
}

export async function updateScheduledTaskSchedule(
  scheduleId: string,
  payload: ScheduledTaskSchedulePayload
): Promise<ScheduledTaskSchedule> {
  return parseSchedule(await requestJson<unknown>(schedulePath(scheduleId), {
    method: 'PUT',
    body: JSON.stringify(payload)
  }));
}

export async function enableScheduledTaskSchedule(scheduleId: string): Promise<ScheduledTaskSchedule> {
  return parseSchedule(await requestJson<unknown>(`${schedulePath(scheduleId)}/enable`, {
    method: 'POST'
  }));
}

export async function disableScheduledTaskSchedule(scheduleId: string): Promise<ScheduledTaskSchedule> {
  return parseSchedule(await requestJson<unknown>(`${schedulePath(scheduleId)}/disable`, {
    method: 'POST'
  }));
}

export async function syncScheduledTaskSchedule(scheduleId: string): Promise<ScheduledTaskSchedule> {
  return parseSchedule(await requestJson<unknown>(`${schedulePath(scheduleId)}/sync`, {
    method: 'POST'
  }));
}

export async function triggerScheduledTaskSchedule(scheduleId: string): Promise<ScheduledTaskTriggerRecord> {
  return parseTriggerRecord(await requestJson<unknown>(`${schedulePath(scheduleId)}/trigger`, {
    method: 'POST'
  }));
}

export async function listScheduledTaskTriggers(
  query: ListScheduledTaskTriggersQuery
): Promise<PageResult<ScheduledTaskTriggerRecord>> {
  const params = toPageQuerySearchParams(query);
  setOptionalTextParam(params, 'scheduleId', query.scheduleId);
  setOptionalTextParam(params, 'status', query.status);
  return parsePageResult(
    await requestJson<unknown>(`/scheduled-tasks/triggers?${params}`),
    parseTriggerRecord
  );
}

function schedulePath(scheduleId: string) {
  return `/scheduled-tasks/schedules/${encodeURIComponent(validateInternalId(scheduleId))}`;
}

function definitionPath(definitionId: string) {
  return `/scheduled-tasks/definitions/${encodeURIComponent(validateInternalId(definitionId))}`;
}



function parseDefinition(value: unknown): ScheduledTaskDefinition {
  const raw = object(value);
  if ('executionMode' in raw) throw new Error('Invalid scheduled task');
  return {
    id: id(raw.id),
    metadataScope: metadataScopeField(raw, ['GLOBAL', 'APP']),
    appId: raw.appId == null ? null : id(raw.appId),
    versionNo: versionString(raw.versionNo),
    definitionCode: text(raw.definitionCode),
    definitionName: text(raw.definitionName),
    taskKind: enumValue<ScheduledTaskKind>(raw.taskKind, taskKinds),
    defaultExecutionMode: enumValue<ScheduledTaskExecutionMode>(
      raw.defaultExecutionMode,
      executionModes
    ),
    allowTenantSchedule: booleanValue(raw.allowTenantSchedule),
    description: optionalText(raw.description),
    enabled: booleanValue(raw.enabled),
    updatedAt: optionalText(raw.updatedAt)
  };
}

function parseSchedule(value: unknown): ScheduledTaskSchedule {
  const raw = object(value);
  if ('scheduleType' in raw) throw new Error('Invalid scheduled task');
  return {
    ...parseExecutionContext(raw),
    id: id(raw.id),
    definitionId: id(raw.definitionId),
    definitionCode: optionalText(raw.definitionCode),
    definitionName: optionalText(raw.definitionName),
    scheduleCode: text(raw.scheduleCode),
    scheduleName: text(raw.scheduleName),
    schedulerType: enumValue<ScheduledTaskSchedulerType>(raw.schedulerType, schedulerTypes),
    clusterPolicy: enumValue<ScheduledTaskClusterPolicy>(raw.clusterPolicy, clusterPolicies),
    executionMode: enumValue<ScheduledTaskExecutionMode>(raw.executionMode, executionModes),
    taskKind: enumValue<ScheduledTaskKind>(raw.taskKind, taskKinds),
    triggerType: enumValue<ScheduledTaskTriggerType>(raw.triggerType, triggerTypes),
    cronExpression: optionalText(raw.cronExpression),
    fixedDelaySeconds: optionalNumber(raw.fixedDelaySeconds),
    fixedRateSeconds: optionalNumber(raw.fixedRateSeconds),
    timezone: text(raw.timezone),
    status: enumValue<ScheduledTaskScheduleStatus>(raw.status, scheduleStatuses),
    httpEndpointProfileId: optionalId(raw.httpEndpointProfileId),
    parameters: optionalObject(raw.parameters),
    nextTriggerAt: optionalText(raw.nextTriggerAt),
    updatedAt: optionalText(raw.updatedAt),
    externalSchedulerJobId: optionalId(raw.externalSchedulerJobId),
    externalSchedulerSyncStatus: optionalEnumValue<ScheduledTaskExternalSyncStatus>(
      raw.externalSchedulerSyncStatus,
      externalSyncStatuses
    ),
    externalSchedulerSyncedAt: optionalText(raw.externalSchedulerSyncedAt),
    externalSchedulerError: optionalText(raw.externalSchedulerError)
  };
}

function parseTriggerRecord(value: unknown): ScheduledTaskTriggerRecord {
  const raw = object(value);
  return {
    ...parseExecutionContext(raw),
    id: id(raw.id),
    scheduleId: optionalId(raw.scheduleId),
    definitionId: optionalId(raw.definitionId),
    scheduleCode: optionalText(raw.scheduleCode),
    scheduleName: optionalText(raw.scheduleName),
    triggerType: enumValue<ScheduledTaskTriggerType>(raw.triggerType, triggerTypes),
    status: enumValue<ScheduledTaskTriggerStatus>(raw.status, triggerStatuses),
    executionMode: optionalEnumValue<ScheduledTaskExecutionMode>(raw.executionMode, executionModes),
    asyncJobId: optionalId(raw.asyncJobId),
    nodeId: optionalText(raw.nodeId),
    fireInstanceKey: optionalText(raw.fireInstanceKey),
    startedAt: optionalText(raw.startedAt),
    finishedAt: optionalText(raw.finishedAt),
    durationMs: optionalNumber(raw.durationMs),
    resultSummary: optionalObject(raw.resultSummary),
    message: optionalText(raw.message),
    traceId: optionalText(raw.traceId)
  };
}



function array(value: unknown): unknown[] {
  if (!Array.isArray(value)) {
    throw new Error('Invalid scheduled task');
  }
  return value;
}

function object(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('Invalid scheduled task');
  }
  return value as Record<string, unknown>;
}

function optionalObject(value: unknown): Record<string, unknown> {
  if (value == null) {
    return {};
  }
  return object(value);
}

function text(value: unknown): string {
  if (typeof value !== 'string' || !value.trim()) {
    throw new Error('Invalid scheduled task');
  }
  return value;
}

function optionalText(value: unknown): string | undefined {
  return value == null || value === '' ? undefined : text(value);
}





function optionalNumber(value: unknown): number | undefined {
  if (value == null) {
    return undefined;
  }
  const parsedValue = longNumber(value);
  if (!Number.isInteger(parsedValue) || !Number.isSafeInteger(parsedValue) || parsedValue < 0) {
    throw new Error('Invalid scheduled task');
  }
  return parsedValue;
}

function booleanValue(value: unknown): boolean {
  if (typeof value !== 'boolean') {
    throw new Error('Invalid scheduled task');
  }
  return value;
}

function enumValue<T extends string>(value: unknown, candidates: readonly T[]): T {
  if (typeof value !== 'string' || !candidates.includes(value as T)) {
    throw new Error('Invalid scheduled task');
  }
  return value as T;
}

function optionalEnumValue<T extends string>(value: unknown, candidates: readonly T[]): T | undefined {
  return value == null || value === '' ? undefined : enumValue(value, candidates);
}
