import type {
  ReportDependencyView,
  ReportExecutionId,
  ReportId,
  ReportSnapshotId,
  ReportValidationIssueView,
  ReportVersionId,
  ReportVersionNo
} from './definitionTypes';
import type { ReportScalar } from './formulaTypes';
import type { ReportRepeatRegionView, ReportSlotView } from './snapshotTypes';

export type PreviewReportPayload = {
  reportVersionId?: ReportVersionId;
  expectedVersionNo?: ReportVersionNo;
  expectedDraftVersionNo?: ReportVersionNo;
  parameters: Record<string, ReportScalar>;
};

export type ReportPreviewResult = {
  cellValues: Record<string, ReportScalar>;
  regionResults: Record<string, ReportRepeatRegionView>;
  slotResults: Record<string, ReportSlotView>;
  diagnostics: ReportValidationIssueView[];
  dependencies: ReportDependencyView[];
  datasetExecutionStamps: Record<string, string>;
};

export type SubmitReportExecutionPayload = {
  parameters: Record<string, ReportScalar>;
  idempotencyKey: string;
};

export type ReportExecutionView = {
  id: ReportExecutionId;
  reportDefinitionId: ReportId;
  reportCode?: string | null;
  reportName?: string | null;
  reportVersionId: ReportVersionId;
  asyncJobId: string;
  triggerType: 'MANUAL' | 'API' | 'SCHEDULED';
  status: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
  errorCode?: string | null;
  errorMessage?: string | null;
  submittedAt: string;
  startedAt?: string | null;
  finishedAt?: string | null;
  snapshotId?: ReportSnapshotId | null;
  snapshotAvailable: boolean;
  versionNo: ReportVersionNo;
};

export type ReportExecutionListItem = Omit<ReportExecutionView, 'snapshotAvailable'> & {
  requestedBy: string;
  requesterUsername?: string | null;
  requesterDisplayName?: string | null;
};

export type ReportExecutionRequesterOption = {
  requesterId: string;
  username?: string | null;
  displayName?: string | null;
};
