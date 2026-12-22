import type { MetadataScope } from '../../shared/api/metadataScopeContract';
import type { ExecutionContext } from '../../shared/types/executionScope';

export type ApiId = string;

export type ScheduledTaskSchedulerType = 'SPRING' | 'XXL_JOB' | 'ELASTIC_JOB';
export type ScheduledTaskClusterPolicy = 'SINGLETON' | 'BROADCAST';
export type ScheduledTaskExecutionMode = 'ASYNC_JOB' | 'DIRECT';
export type ScheduledTaskKind = 'CODE' | 'HTTP_CALLBACK';
export type ScheduledTaskTriggerType = 'CRON' | 'FIXED_DELAY' | 'FIXED_RATE' | 'MANUAL';
export type ScheduledTaskScheduleStatus = 'ENABLED' | 'DISABLED';
export type ScheduledTaskExternalSyncStatus = 'NOT_SYNCED' | 'SYNCED' | 'FAILED' | 'DISABLED';
export type ScheduledTaskTriggerStatus = 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'SKIPPED';

export type ScheduledTaskDefinitionScope = Extract<MetadataScope, 'GLOBAL' | 'APP'>;

export type ScheduledTaskDefinition = {
  metadataScope: ScheduledTaskDefinitionScope;
  appId: ApiId | null;
  versionNo: string;
  id: ApiId;
  definitionCode: string;
  definitionName: string;
  taskKind: ScheduledTaskKind;
  defaultExecutionMode: ScheduledTaskExecutionMode;
  allowTenantSchedule: boolean;
  description?: string;
  enabled: boolean;
  updatedAt?: string;
};

export type ScheduledTaskSchedule = ExecutionContext & {
  id: ApiId;
  definitionId: ApiId;
  definitionCode?: string;
  definitionName?: string;
  scheduleCode: string;
  scheduleName: string;
  schedulerType: ScheduledTaskSchedulerType;
  clusterPolicy: ScheduledTaskClusterPolicy;
  executionMode: ScheduledTaskExecutionMode;
  taskKind: ScheduledTaskKind;
  triggerType: ScheduledTaskTriggerType;
  cronExpression?: string;
  fixedDelaySeconds?: number;
  fixedRateSeconds?: number;
  timezone: string;
  status: ScheduledTaskScheduleStatus;
  httpEndpointProfileId?: ApiId;
  parameters: Record<string, unknown>;
  nextTriggerAt?: string;
  updatedAt?: string;
  externalSchedulerJobId?: ApiId;
  externalSchedulerSyncStatus?: ScheduledTaskExternalSyncStatus;
  externalSchedulerSyncedAt?: string;
  externalSchedulerError?: string;
};

export type ScheduledTaskSchedulePayload = {
  definitionId?: ApiId;
  scheduleCode?: string;
  scheduleName?: string;
  schedulerType?: ScheduledTaskSchedulerType;
  clusterPolicy?: ScheduledTaskClusterPolicy;
  executionMode?: ScheduledTaskExecutionMode;
  triggerType?: ScheduledTaskTriggerType;
  cronExpression?: string;
  fixedDelaySeconds?: number;
  fixedRateSeconds?: number;
  timezone?: string;
  httpEndpointProfileId?: ApiId;
  parameters?: Record<string, unknown>;
};

export type ScheduledTaskTriggerRecord = ExecutionContext & {
  id: ApiId;
  scheduleId?: ApiId;
  definitionId?: ApiId;
  scheduleCode?: string;
  scheduleName?: string;
  triggerType: ScheduledTaskTriggerType;
  status: ScheduledTaskTriggerStatus;
  executionMode?: ScheduledTaskExecutionMode;
  asyncJobId?: ApiId;
  nodeId?: string;
  fireInstanceKey?: string;
  startedAt?: string;
  finishedAt?: string;
  durationMs?: number;
  resultSummary: Record<string, unknown>;
  message?: string;
  traceId?: string;
};
