import { internalId as validateInternalId } from './strictValues';
import * as w from './wire';
import type {
  ReportDefinitionSummary,
  ReportDefinitionPayload,
  ReportId,
  ReportListQuery,
  ReportSnapshotId,
  ReportVersionDetail,
  ReportRuntimeDefinition,
  ReportVersionId,
  ReportVersionNo,
  SaveReportDraftPayload
} from '../../entities/reporting/definitionTypes';
import type {
  PreviewReportPayload,
  ReportExecutionRequesterOption,
  ReportExecutionView,
  ReportPreviewResult,
  SubmitReportExecutionPayload
} from '../../entities/reporting/executionTypes';
import type {
  CreateReportExportPayload,
  ReportExportView,
  ReportSnapshotView,
  ReportRepeatRowView,
  ReportTablePageRow
} from '../../entities/reporting/snapshotTypes';
import type { CreateReportSnapshotSharePayload, ReportSnapshotShareView, SharedReportSnapshotView } from '../../entities/reporting/shareTypes';
import type { ReportRendererCatalogItem } from '../../entities/reporting/rendererTypes';
import type { CreateReportSchedulePayload, ReportScheduleView, UpdateReportSchedulePayload } from '../../entities/reporting/scheduleTypes';
import type {
  InvalidateReportPlanCachePayload,
  ReportOperationsCacheStats,
  ReportOperationsOverview,
  ReportOperationsQuota,
  ReportOperationsTrends
} from '../../entities/reporting/operationsTypes';
import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageResult } from './pageTypes';

export const reportingApi = {
  listRendererCatalog() {
    return requestJson<ReportRendererCatalogItem[]>('/reports/catalog/renderers');
  },

  async listCatalogDatasets(query: { pageNo: number; pageSize: number; keyword?: string } = { pageNo: 1, pageSize: 100 }): Promise<PageResult<ReportCatalogDataset>> {
    const params = toPageQuerySearchParams(query);
    if (query.keyword?.trim()) params.set('keyword', query.keyword.trim());
    return parsePageResult(await requestJson<unknown>(`/reports/catalog/datasets?${params.toString()}`), parseCatalogDataset);
  },

  async getCatalogDataset(datasetVersionId: string): Promise<ReportCatalogDataset> {
    const dataset = parseCatalogDataset(await requestJson<unknown>(`/reports/catalog/datasets/${validateInternalId(datasetVersionId)}`));
    if (dataset.datasetVersionId !== datasetVersionId) throw new Error('返回的数据集版本与请求不一致');
    return dataset;
  },

  async getBoundCatalogDataset(reportId: string, reportVersionId: string, datasetVersionId: string): Promise<ReportCatalogDataset> {
    const params = new URLSearchParams({ reportId: validateInternalId(reportId), reportVersionId: validateInternalId(reportVersionId) });
    const dataset = parseCatalogDataset(await requestJson<unknown>(`/reports/catalog/datasets/${validateInternalId(datasetVersionId)}/binding?${params.toString()}`));
    if (dataset.datasetVersionId !== datasetVersionId) throw new Error('返回的数据集版本与请求不一致');
    return { ...dataset, boundOnly: true };
  },

  async listReports(query: ReportListQuery): Promise<PageResult<ReportDefinitionSummary>> {
    const params = toPageQuerySearchParams(query);
    if (query.keyword?.trim()) {
      params.set('keyword', query.keyword.trim());
    }
    if (query.enabled !== undefined) {
      params.set('enabled', String(query.enabled));
    }
    return parsePageResult(
      await requestJson<unknown>(`/reports?${params.toString()}`), parseDefinition
    );
  },

  createReport(payload: CreateReportPayload) {
    return requestJson<unknown>(`/reports`, json('POST', payload)).then(parseCreatedReport);
  },

  getReport(reportId: ReportId) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}`).then(parseDefinition);
  },

  getPublishedByCode(reportCode: string) {
    return requestJson<unknown>(`/reports/by-code/${encodeURIComponent(reportCode)}/published`).then(parseVersionDetail);
  },

  getRuntimeDefinitionByCode(reportCode: string) {
    return requestJson<unknown>(`/reports/by-code/${encodeURIComponent(reportCode)}/runtime-definition`).then(parseRuntimeDefinition);
  },

  async listVersions(reportId: ReportId, query: { pageNo: number; pageSize: number }): Promise<PageResult<ReportVersionSummary>> {
    return parsePageResult(
      await requestJson<unknown>(`/reports/${validateInternalId(reportId)}/versions?${toPageQuerySearchParams(query).toString()}`), parseVersion
    );
  },

  getVersion(reportId: ReportId, versionId: ReportVersionId) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/versions/${validateInternalId(versionId)}`).then(parseVersionDetail);
  },

  archiveReport(reportId: ReportId, expectedDefinitionVersionNo: string) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/archive`, json('POST', { expectedDefinitionVersionNo })).then(parseDefinition);
  },

  enableReport(reportId: ReportId, expectedDefinitionVersionNo: string) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/enable`, json('POST', { expectedDefinitionVersionNo })).then(parseDefinition);
  },

  saveDraft(reportId: ReportId, payload: SaveReportDraftPayload) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/draft`, json('PUT', payload)).then(parseVersionDetail);
  },

  getDraft(reportId: ReportId) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/draft`).then(parseVersionDetail);
  },

  createDraft(reportId: ReportId, payload: CreateReportDraftPayload) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/drafts`, json('POST', payload)).then(parseVersionDetail);
  },

  validate(reportId: ReportId, payload: ValidateReportPayload) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/validate`, json('POST', payload)).then(parseVersionDetail);
  },

  preview(reportId: ReportId, payload: PreviewReportPayload) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/preview`, json('POST', payload)).then(parsePreview);
  },

  publish(reportId: ReportId, payload: PublishReportPayload) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/publish`, json('POST', payload)).then(parseVersion);
  },

  submitExecution(reportCode: string, payload: SubmitReportExecutionPayload) {
    const { idempotencyKey, ...body } = payload;
    return requestJson<unknown>(`/reports/${reportCode}/executions`, json('POST', body, { 'Idempotency-Key': idempotencyKey })).then(parseExecution);
  },

  getExecution(executionId: import('../../entities/reporting/definitionTypes').ReportExecutionId) {
    return requestJson<unknown>(`/report-executions/${validateInternalId(executionId)}`).then(parseExecution);
  },

  cancelExecution(executionId: import('../../entities/reporting/definitionTypes').ReportExecutionId) {
    return requestJson<unknown>(`/report-executions/${validateInternalId(executionId)}/cancel`, json('POST', {})).then(parseExecution);
  },

  async listExecutions(query: ReportExecutionListQuery): Promise<PageResult<import('../../entities/reporting/executionTypes').ReportExecutionListItem>> {
    const params = managementParams(query, ['reportDefinitionId', 'status', 'triggerType', 'createdFrom', 'createdTo', 'requesterId', 'traceId']);
    return parsePageResult(await requestJson<unknown>(`/report-executions?${params.toString()}`), parseExecutionList);
  },

  listExecutionRequesterOptions(query: { keyword?: string } = {}) {
    const params = new URLSearchParams();
    if (query.keyword?.trim()) {
      params.set('keyword', query.keyword.trim());
    }
    const suffix = params.toString();
    return requestJson<unknown>(`/report-executions/requesters${suffix ? `?${suffix}` : ''}`).then(w.list(parseRequester));
  },

  getSnapshot(snapshotId: ReportSnapshotId) {
    return requestJson<unknown>(`/report-snapshots/${validateInternalId(snapshotId)}`).then(parseSnapshot);
  },

  getSnapshotForViewer(snapshotId: ReportSnapshotId) {
    return requestJson<unknown>(`/report-snapshots/${validateInternalId(snapshotId)}/viewer`).then(parseSnapshot);
  },

  async getSnapshotRegion(snapshotId: ReportSnapshotId, regionKey: string, pageNo: number, pageSize: number): Promise<PageResult<ReportRepeatRowView>> {
    return parsePageResult(await requestJson<unknown>(`/report-snapshots/${validateInternalId(snapshotId)}/regions/${encodeURIComponent(regionKey)}?${toPageQuerySearchParams({ pageNo, pageSize }).toString()}`));
  },

  async listSnapshots(query: ReportSnapshotListQuery): Promise<PageResult<import('../../entities/reporting/snapshotTypes').ReportSnapshotListItem>> {
    const params = managementParams(query, ['reportDefinitionId', 'reportVersionId', 'shared', 'exportStatus', 'createdFrom', 'createdTo']);
    return parsePageResult(await requestJson<unknown>(`/report-snapshots?${params.toString()}`), parseSnapshotList);
  },

  async getSnapshotSlot(
    snapshotId: ReportSnapshotId,
    slotKey: string,
    pageNo: number,
    pageSize: number
  ): Promise<PageResult<ReportTablePageRow>> {
    return parsePageResult(
      await requestJson<unknown>(
        `/report-snapshots/${validateInternalId(snapshotId)}/slots/${encodeURIComponent(slotKey)}?pageNo=${pageNo}&pageSize=${pageSize}`
      )
    );
  },

  createSnapshotExport(snapshotId: ReportSnapshotId, payload: CreateReportExportPayload) {
    return requestJson<unknown>(`/report-snapshots/${validateInternalId(snapshotId)}/exports`, json('POST', payload)).then(parseExport);
  },

  getSnapshotExport(snapshotId: ReportSnapshotId, exportId: string) {
    return requestJson<unknown>(`/report-snapshots/${validateInternalId(snapshotId)}/exports/${validateInternalId(exportId)}`).then(parseExport);
  },

  createSnapshotShare(snapshotId: ReportSnapshotId, payload: CreateReportSnapshotSharePayload) {
    return requestJson<unknown>(`/report-snapshots/${validateInternalId(snapshotId)}/shares`, json('POST', payload)).then(parseShare);
  },

  async listSnapshotShares(snapshotId: ReportSnapshotId, query: { pageNo: number; pageSize: number }) {
    return parsePageResult<ReportSnapshotShareView>(await requestJson<unknown>(`/report-snapshots/${validateInternalId(snapshotId)}/shares?${toPageQuerySearchParams(query).toString()}`), parseShare);
  },

  revokeSnapshotShare(snapshotId: ReportSnapshotId, shareId: string, expectedVersionNo: string) {
    return requestJson<unknown>(`/report-snapshots/${validateInternalId(snapshotId)}/shares/${validateInternalId(shareId)}/revoke`, json('POST', { expectedVersionNo })).then(parseShare);
  },

  getPublicShare(token: string) {
    return requestJson<unknown>(`/report-shares/${encodeURIComponent(token)}`).then(parseSharedSnapshot);
  },

  getPublicShareForViewer(token: string) {
    return requestJson<unknown>(`/report-shares/${encodeURIComponent(token)}/viewer`).then(parseSharedSnapshot);
  },

  async getPublicShareRegion(token: string, regionKey: string, pageNo: number, pageSize: number): Promise<PageResult<ReportRepeatRowView>> {
    return parsePageResult(await requestJson<unknown>(`/report-shares/${encodeURIComponent(token)}/regions/${encodeURIComponent(regionKey)}?${toPageQuerySearchParams({ pageNo, pageSize }).toString()}`));
  },

  async getPublicShareSlot(
    token: string,
    slotKey: string,
    pageNo: number,
    pageSize: number
  ): Promise<PageResult<ReportTablePageRow>> {
    return parsePageResult(
      await requestJson<unknown>(
        `/report-shares/${encodeURIComponent(token)}/slots/${encodeURIComponent(slotKey)}?pageNo=${pageNo}&pageSize=${pageSize}`
      )
    );
  },

  async listReportSchedules(query: ReportScheduleListQuery): Promise<PageResult<ReportScheduleView>> {
    const params = managementParams(query, ['reportDefinitionId']);
    return parsePageResult<ReportScheduleView>(
      await requestJson<unknown>(`/report-schedules?${params.toString()}`), parseSchedule
    );
  },

  createReportSchedule(reportId: ReportId, payload: CreateReportSchedulePayload) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/schedules`, json('POST', { ...payload, selectionMode: payload.selectionMode ?? 'FIXED' })).then(parseSchedule);
  },

  updateReportSchedule(reportId: ReportId, scheduleId: string, payload: UpdateReportSchedulePayload) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/schedules/${validateInternalId(scheduleId)}`, json('PUT', { ...payload, selectionMode: payload.selectionMode ?? 'FIXED' })).then(parseSchedule);
  },

  enableReportSchedule(reportId: ReportId, scheduleId: string) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/schedules/${validateInternalId(scheduleId)}/enable`, json('POST', {})).then(parseSchedule);
  },

  disableReportSchedule(reportId: ReportId, scheduleId: string) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/schedules/${validateInternalId(scheduleId)}/disable`, json('POST', {})).then(parseSchedule);
  },

  triggerReportSchedule(reportId: ReportId, scheduleId: string) {
    return requestJson<unknown>(`/reports/${validateInternalId(reportId)}/schedules/${validateInternalId(scheduleId)}/trigger`, json('POST', {})).then(parseExecution);
  },

  getReportOperationsOverview() {
    return requestJson<unknown>('/reports/operations/overview').then(parseOverview);
  },

  getReportOperationsQuotas() {
    return requestJson<unknown>('/reports/operations/quotas').then(w.list(parseQuota));
  },

  getReportOperationsTrends() {
    return requestJson<unknown>('/reports/operations/trends').then(parseTrends);
  },

  invalidateReportPlanCache(payload: InvalidateReportPlanCachePayload = {}) {
    return requestJson<unknown>('/reports/operations/cache/invalidate', json('POST', payload)).then(parseCache);
  }
};

export type ReportExecutionListQuery = { pageNo: number; pageSize: number; reportDefinitionId?: string; status?: string; triggerType?: string; createdFrom?: string; createdTo?: string; requesterId?: string; traceId?: string };
export type ReportSnapshotListQuery = { pageNo: number; pageSize: number; reportDefinitionId?: string; reportVersionId?: string; shared?: boolean; exportStatus?: string; createdFrom?: string; createdTo?: string };
export type ReportScheduleListQuery = { pageNo: number; pageSize: number; reportDefinitionId?: string };

function managementParams<T extends ReportExecutionListQuery | ReportSnapshotListQuery | ReportScheduleListQuery>(
  query: T, keys: (keyof T & string)[]
) {
  const params = toPageQuerySearchParams(query);
  for (const key of keys) {
    const value = query[key];
    if (value === undefined || value === '') continue;
    const internalId = key === 'reportDefinitionId' || key === 'reportVersionId' || key === 'requesterId';
    params.set(key, internalId ? w.id(value) : String(value));
  }
  return params;
}

export type CreateReportPayload = {
  code: string;
  name: string;
  description?: string;
  definition: ReportDefinitionPayload;
};

export type CreatedReport = Pick<ReportDefinitionSummary, 'id' | 'code' | 'name' | 'enabled' | 'versionNo'>;

export type ReportVersionSummary = Pick<ReportVersionDetail, 'id' | 'reportDefinitionId' | 'revisionNo' | 'status' | 'versionNo'>;

export type ReportCatalogDataset = {
  boundOnly?: true;
  datasetId: string;
  datasetCode: string;
  datasetName: string;
  datasetVersionId: string;
  revisionNo: number;
  contentDigest: string;
  maximumRows: number;
  outputFields: Array<{ fieldKey: string; valueType: string }>;
  inputParameters: Array<{ parameterKey: string; valueType: string; required: boolean }>;
};

export type ValidateReportPayload = Pick<SaveReportDraftPayload, 'draftVersionId' | 'expectedVersionNo'>;

export type PublishReportPayload = {
  expectedDraftVersionNo: ReportVersionDetail['versionNo'];
};

export type CreateReportDraftPayload = {
  expectedDefinitionVersionNo: ReportVersionNo;
  sourceVersionId?: ReportVersionId | null;
};

function json(method: 'POST' | 'PUT', body: unknown, headers?: Record<string, string>): RequestInit {
  const fields = w.object(body);
  for (const key of ['draftVersionId', 'reportVersionId', 'sourceVersionId']) {
    if (fields[key] != null) w.id(fields[key]);
  }
  for (const key of ['expectedVersionNo', 'expectedDraftVersionNo', 'expectedDefinitionVersionNo']) {
    if (fields[key] !== undefined) w.long(fields[key]);
  }
  if (fields.definition !== undefined) validateDefinitionReferences(fields.definition);
  return {
    method,
    headers: {
      'Content-Type': 'application/json',
      ...headers
    },
    body: JSON.stringify(body)
  };
}

// Report payloads include documented JSON presentation/formula content. Validate the
// persisted references and lifecycle contract while keeping those JSON values intact.
function reportRecord<T>(shape: Record<string, w.Parser<unknown>>): w.Parser<T> {
  const parse = w.record(shape);
  return value => ({ ...w.object(value), ...parse(value) }) as T;
}
const executionStatus = w.oneOf(['QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED'] as const);
const versionStatus = w.oneOf(['DRAFT', 'PUBLISHED', 'ARCHIVED', 'SEALED', 'WITHDRAWN'] as const);
const exportFormat = w.oneOf(['XLSX', 'PDF', 'PNG'] as const);
const commonVersion = { id: w.id, reportDefinitionId: w.id, revisionNo: w.positiveInteger, status: versionStatus, versionNo: w.long };
const parseCreatedReport = reportRecord<CreatedReport>({ id: w.id, code: w.text, name: w.text, enabled: w.boolean, versionNo: w.long });
const parseDefinition = reportRecord<ReportDefinitionSummary>({ id: w.id, code: w.text, name: w.text, enabled: w.boolean, currentDraftVersionId: w.nullable(w.id), currentPublishedVersionId: w.nullable(w.id), versionNo: w.long });
function validateDefinitionReferences(value: unknown) {
  const definition = w.object(value);
  w.list(w.record({ datasetVersionId: w.id }))(definition.datasets);
  return definition;
}
const parseVersion = reportRecord<ReportVersionSummary>(commonVersion);
const parseVersionDetail = reportRecord<ReportVersionDetail>({ ...commonVersion, definition: validateDefinitionReferences, validation: w.nullable(parseValidation) });
const parseRuntimeDefinition = reportRecord<ReportRuntimeDefinition>({ version: parseVersionDetail, managed: w.boolean });
const executionFields = { id: w.id, reportDefinitionId: w.id, reportVersionId: w.id, asyncJobId: w.id,
  triggerType: w.oneOf(['MANUAL', 'API', 'SCHEDULED'] as const), status: executionStatus, snapshotId: w.nullable(w.id), versionNo: w.long };
const parseExecution = reportRecord<ReportExecutionView>(executionFields);
const parseExecutionList = reportRecord<import('../../entities/reporting/executionTypes').ReportExecutionListItem>({ ...executionFields, requestedBy: w.id });
const parseRequester = reportRecord<ReportExecutionRequesterOption>({ requesterId: w.id });
const parseManifest = reportRecord<ReportSnapshotView['manifest']>({ executionId: w.id, reportDefinitionId: w.id, reportVersionId: w.id,
  encodedPayloadBytes: w.long, repeatRegionRowCounts: value => Object.fromEntries(Object.entries(w.object(value)).map(([key, count]) => [key, w.long(count)])) });
const snapshotFields = { id: w.id, executionId: w.id, reportDefinitionId: w.id, reportVersionId: w.id, manifest: parseManifest };
const parseSnapshot = reportRecord<ReportSnapshotView>(snapshotFields);
const parseSharedSnapshot = reportRecord<SharedReportSnapshotView>(snapshotFields);
const parseExport = reportRecord<ReportExportView>({ id: w.id, snapshotId: w.id, asyncJobId: w.id, status: executionStatus, format: exportFormat });
const parseExportMetadata = reportRecord<Pick<ReportExportView, 'id' | 'format' | 'status' | 'createdAt' | 'finishedAt'>>({ id: w.id, status: executionStatus, format: exportFormat });
const parseSnapshotList = reportRecord<import('../../entities/reporting/snapshotTypes').ReportSnapshotListItem>({ id: w.id, executionId: w.id,
  reportDefinitionId: w.id, reportVersionId: w.id, exports: w.list(parseExportMetadata) });
const parseShare = reportRecord<ReportSnapshotShareView>({ id: w.id, snapshotId: w.id, status: w.oneOf(['ACTIVE', 'REVOKED'] as const),
  allowedViewType: w.oneOf(['WORKBOOK', 'CUSTOM'] as const), versionNo: w.long });
const parseSchedule = reportRecord<ReportScheduleView>({ id: w.id, reportDefinitionId: w.id, reportVersionId: w.nullable(w.id),
  selectionMode: w.oneOf(['FOLLOW', 'FIXED'] as const), routeBindingId: w.nullable(w.id), scheduledTaskScheduleId: w.id,
  lastExecutionId: w.nullable(w.id), lastSnapshotId: w.nullable(w.id), status: w.oneOf(['ENABLED', 'DISABLED'] as const), versionNo: w.long });
const parseCatalogDataset = reportRecord<ReportCatalogDataset>({ datasetId: w.id, datasetVersionId: w.id, revisionNo: w.positiveInteger });
const cacheFields = { hits: w.long, misses: w.long, puts: w.long, invalidations: w.long, degraded: w.long, estimatedSize: w.long, hitRate: w.decimal };
const parseCache = reportRecord<ReportOperationsCacheStats>(cacheFields);
const parseOverview = reportRecord<ReportOperationsOverview>({ activeExecutions: w.long, activeExports: w.long, recentFailures: w.long,
  cache: parseCache, storage: w.list(reportRecord({ snapshotCount: w.long, payloadBytes: w.long, maxPayloadBytes: w.long })),
  failures: w.list(reportRecord({ executionId: w.id, reportDefinitionId: w.id, reportVersionId: w.id })) });
const parseQuota = reportRecord<ReportOperationsQuota>({ limit: w.long, current: w.long, allowed: w.boolean });
const parseTrends = reportRecord<ReportOperationsTrends>({ buckets: w.list(reportRecord({ executions: w.long, failedExecutions: w.long,
  exports: w.long, snapshots: w.long, snapshotBytes: w.long })) });

function parseDependency(value: unknown) {
  return reportRecord({ resourceId: w.nullable(w.id), dependencyType: w.oneOf(['BI_DATASET_VERSION', 'BI_METRIC_VERSION', 'REPORT_FUNCTION', 'REPORT_RENDERER'] as const) })(value);
}
function parseValidation(value: unknown) {
  return reportRecord({ dependencies: w.list(parseDependency) })(value);
}
const parsePreview = reportRecord<ReportPreviewResult>({ dependencies: w.list(parseDependency) });
