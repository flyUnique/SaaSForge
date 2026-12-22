import type { ReportSnapshotId, ReportWorkbookViewDefinition } from './definitionTypes';
import type { ReportSnapshotView } from './snapshotTypes';

export type CreateReportSnapshotSharePayload = { expiresAt?: string; allowedViewType?: 'WORKBOOK' | 'CUSTOM' };
export type ReportSnapshotShareView = { id: string; snapshotId: ReportSnapshotId; shareCode: string; status: 'ACTIVE' | 'REVOKED'; expiresAt: string; allowedViewType: 'WORKBOOK' | 'CUSTOM'; allowExport: boolean; versionNo: string; token?: string | null };
export type SharedReportSnapshotView = ReportSnapshotView & {
  workbookProjection?: ReportWorkbookViewDefinition | null;
};
