import type { ReportId, ReportVersionId } from './definitionTypes';
import type { ReportExecutionView } from './executionTypes';
import type { ReportScalar } from './formulaTypes';

export type ReportScheduleId = string;

export type ReportScheduleStatus = 'ENABLED' | 'DISABLED';
export type ReportScheduleSelectionMode = 'FIXED' | 'FOLLOW';

export type ReportScheduleView = {
  id: ReportScheduleId;
  reportDefinitionId: ReportId;
  reportCode: string;
  reportVersionId: ReportVersionId | null;
  selectionMode?: ReportScheduleSelectionMode;
  routeBindingId?: string | null;
  scheduledTaskScheduleId: string;
  scheduleName: string;
  cronExpression: string;
  timezone: string;
  parameters: Record<string, ReportScalar>;
  notificationPolicy: Record<string, unknown>;
  sharePolicy: Record<string, unknown>;
  status: ReportScheduleStatus;
  lastExecutionId: string | null;
  lastSnapshotId: string | null;
  lastTriggerAt: string | null;
  nextTriggerAt: string | null;
  createdAt: string;
  updatedAt: string;
  versionNo: string;
};

export type CreateReportSchedulePayload = {
  reportVersionId?: ReportVersionId | null;
  selectionMode?: ReportScheduleSelectionMode;
  scheduleName: string;
  cronExpression: string;
  timezone: string;
  parameters: Record<string, ReportScalar>;
  notificationPolicy: Record<string, unknown>;
  sharePolicy: Record<string, unknown>;
  enabled: boolean;
};

export type UpdateReportSchedulePayload = CreateReportSchedulePayload;

export type ReportScheduleTriggerResult = ReportExecutionView;
