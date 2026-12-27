import type { ReportExportView, ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import type { ReportVersionDetail, ReportWorkbookViewDefinition } from '../../../entities/reporting/definitionTypes';
import { createFileAccessUrl } from '../../../shared/api/fileApi';
import { reportingApi } from '../../../shared/api/reportingApi';
import { downloadUrl } from '../../../shared/utils/downloadBlob';
import type { ReportExecutionGateway } from '../execution/ReportRunPanel';

/** A business gateway must enforce object ownership on the server; parameter locks are only UI controls. */
export type ReportRuntimeSnapshot = ReportSnapshotView & { workbookProjection?: ReportWorkbookViewDefinition };

export type ReportRuntimeGateway = Pick<typeof reportingApi,
  'getSnapshotSlot' | 'getSnapshotRegion'
> & Partial<ReportExecutionGateway> & Partial<Pick<typeof reportingApi, 'getRuntimeDefinitionByCode' | 'getPublishedByCode' | 'getVersion' | 'createSnapshotExport' | 'getSnapshotExport'>> & {
  getSnapshot: (snapshotId: string) => Promise<ReportRuntimeSnapshot>;
  downloadExport?: (snapshotId: string, result: ReportExportView, signal?: AbortSignal) => Promise<void>;
};

export type ReportRuntimeResult = {
  snapshot: ReportSnapshotView;
  projection?: ReportWorkbookViewDefinition;
  revisionNo?: number;
};

export async function resolveSnapshotResult(
  snapshot: ReportRuntimeSnapshot,
  gateway: ReportRuntimeGateway,
  selected?: ReportVersionDetail
): Promise<ReportRuntimeResult> {
  const { reportVersionId, reportDefinitionId, workbookProjection } = snapshot;
  // Routing may change after the form opens. Never label a different execution with the form's revision.
  const matches = selected?.id === reportVersionId && selected.reportDefinitionId === reportDefinitionId;
  if (workbookProjection || matches || snapshot.presentation?.viewType === 'CUSTOM') {
    return {
      snapshot,
      projection: workbookProjection ?? (matches ? selected.definition : undefined),
      revisionNo: matches ? selected.revisionNo : undefined
    };
  }
  if (!gateway.getVersion) throw new Error('工作簿展示定义不可用');
  const pinned = await gateway.getVersion(reportDefinitionId, reportVersionId);
  if (pinned.id !== reportVersionId || pinned.reportDefinitionId !== reportDefinitionId) throw new Error('快照版本与定义不一致');
  return { snapshot, projection: pinned.definition, revisionNo: pinned.revisionNo };
}

export const defaultReportRuntimeGateway: ReportRuntimeGateway = {
  getRuntimeDefinitionByCode: (code) => reportingApi.getRuntimeDefinitionByCode(code),
  getPublishedByCode: (code) => reportingApi.getPublishedByCode(code),
  getVersion: (id, version) => reportingApi.getVersion(id, version),
  getSnapshotSlot: (id, key, page, size) => reportingApi.getSnapshotSlot(id, key, page, size),
  getSnapshotRegion: (id, key, page, size) => reportingApi.getSnapshotRegion(id, key, page, size),
  submitExecution: (code, command) => reportingApi.submitExecution(code, command),
  getExecution: (id) => reportingApi.getExecution(id),
  cancelExecution: (id) => reportingApi.cancelExecution(id),
  createSnapshotExport: (id, command) => reportingApi.createSnapshotExport(id, command),
  getSnapshotExport: (id, exportId) => reportingApi.getSnapshotExport(id, exportId),
  getSnapshot: (id) => reportingApi.getSnapshotForViewer(id),
  async downloadExport(snapshotId, result, signal) {
    if (!result.fileCode) throw new Error('导出文件尚不可用');
    const access = await createFileAccessUrl(result.fileCode, { action: 'DOWNLOAD', bizType: 'REPORT_SNAPSHOT', bizId: snapshotId });
    if (signal?.aborted) return;
    if (result.format === 'XLSX') downloadUrl(access.url, access.filename);
    else window.open(access.url, '_blank', 'noopener,noreferrer');
  }
};
