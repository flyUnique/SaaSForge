import type { ReportExecutionId, ReportId, ReportVersionId } from './definitionTypes';

export type SerializedLong = string;

export type ReportOperationsCacheStats = {
  hits: SerializedLong;
  misses: SerializedLong;
  puts: SerializedLong;
  invalidations: SerializedLong;
  degraded: SerializedLong;
  estimatedSize: SerializedLong;
  hitRate: number;
};

export type ReportOperationsStorageSummary = {
  storageType: string;
  snapshotCount: SerializedLong;
  payloadBytes: SerializedLong;
  maxPayloadBytes: SerializedLong;
};

export type ReportOperationsFailure = {
  executionId: ReportExecutionId;
  reportDefinitionId: ReportId;
  reportCode?: string | null;
  reportName?: string | null;
  reportVersionId: ReportVersionId;
  reportRevisionNo?: number | null;
  reportVersionStatus?: string | null;
  errorCode: string;
  submittedAt: string;
  finishedAt?: string | null;
};

export type ReportOperationsOverview = {
  activeExecutions: SerializedLong;
  activeExports: SerializedLong;
  recentFailures: SerializedLong;
  cache: ReportOperationsCacheStats;
  storage: ReportOperationsStorageSummary[];
  failures: ReportOperationsFailure[];
};

export type ReportOperationsQuota = {
  operation: 'PREVIEW' | 'EXECUTION' | 'EXPORT' | string;
  scope: 'TENANT' | 'APP' | 'USER' | string;
  limit: SerializedLong;
  current: SerializedLong;
  allowed: boolean;
  reasonCode?: string | null;
};

export type ReportOperationsTrendBucket = {
  bucketStart: string;
  executions: SerializedLong;
  failedExecutions: SerializedLong;
  exports: SerializedLong;
  snapshots: SerializedLong;
  snapshotBytes: SerializedLong;
};

export type ReportOperationsTrends = {
  buckets: ReportOperationsTrendBucket[];
};

export type InvalidateReportPlanCachePayload = {
  reportVersionId?: ReportVersionId;
};
