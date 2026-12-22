import { internalId as validateInternalId } from './strictValues';
import { internalId as id, optionalInternalId as optionalId, versionString } from './strictValues';
import type {
  BiDatasetListQuery,
  BiDatasetPreviewRequest,
  BiDatasetQueryResult,
  BiDatasetSummary,
  BiDatasetVersion,
  BiExpectedVersionPayload,
  BiMetadataPayload,
  BiPublishedQuery,
  CreateDatasetPayload,
  DatasetParameterBinding,
  UpdateDatasetDraftPayload
} from '../../entities/bi/catalogTypes';
import {
  biDataScopeEnforcements
} from '../../entities/bi/catalogTypes';
import type {
  BiId,
  BiScalar,
  BiScalarType,
  BiValidationResult,
  BiVersionNo,
  BiVersionStatus
} from '../../entities/bi/commonTypes';
import {
  biScalarTypes,
  biVersionStatuses
} from '../../entities/bi/commonTypes';
import type {
  BiChartData,
  BiChartListQuery,
  BiChartPreviewRequest,
  BiChartSummary,
  BiChartVersion,
  BiDimensionListQuery,
  BiDimensionSummary,
  BiDimensionVersion,
  BiMetricListQuery,
  BiMetricSummary,
  BiMetricVersion,
  CreateChartPayload,
  CreateDimensionPayload,
  CreateMetricPayload,
  UpdateChartDraftPayload,
  UpdateDimensionDraftPayload,
  UpdateMetricDraftPayload
} from '../../entities/bi/visualizationTypes';
import {
  biChartTypes,
  biChartDimensionRoles,
  biChartMetricRoles,
  biChartNullOrders,
  biChartSortDirections,
  biChartSortTargets,
  biDimensionSemanticTypes,
  biFilterOperators,
  biMetricEmptyValuePolicies,
  biMetricAggregations,
  biTimeGranularities,
} from '../../entities/bi/visualizationTypes';
import type {
  BiCsvExportRequest,
  BiDashboardDefinition,
  BiDashboardChartView,
  BiDashboardFilter,
  BiDashboardFilterBinding,
  BiDashboardListQuery,
  BiDashboardPreview,
  BiDashboardQueryRequest,
  BiDashboardQueryResult,
  BiDashboardRendererSpec,
  BiDashboardShareLink,
  BiDashboardSummary,
  BiDashboardVersion,
  BiDashboardWidget,
  BiExportFileReference,
  BiPngAuthorization,
  CreateDashboardPayload,
  UpdateDashboardDraftPayload,
  UpdateDashboardNavigationPayload
} from '../../entities/bi/dashboardTypes';
import {
  biDashboardRendererTypes,
  biWidgetStatuses
} from '../../entities/bi/dashboardTypes';
import { requestJson } from './httpClient';
import { setOptionalTextParam } from './queryParams';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageResult } from './pageTypes';

type RawRecord = Record<string, unknown>;

const datasetSummaryKeys = [
  'datasetId',
  'code',
  'name',
  'description',
  'currentPublishedVersionId',
  'enabled',
  'createdBy',
  'updatedBy',
  'versionNo'
] as const;

const datasetVersionKeys = [
  'versionId',
  'datasetId',
  'revisionNo',
  'status',
  'queryVersionId',
  'parameterSchemaSnapshot',
  'outputSchemaSnapshot',
  'bindings',
  'maxRows',
  'queryTimeoutSeconds',
  'cacheTtlSeconds',
  'versionNo',
  'validation',
  'audit'
] as const;

const dimensionSummaryKeys = [
  'dimensionId',
  'datasetId',
  'code',
  'name',
  'description',
  'currentPublishedVersionId',
  'enabled',
  'versionNo'
] as const;

const dimensionVersionKeys = [
  'versionId',
  'dimensionId',
  'datasetId',
  'datasetVersionId',
  'revisionNo',
  'status',
  'sourceColumn',
  'valueType',
  'semanticType',
  'temporalSemantics',
  'timeGranularities',
  'filterOperators',
  'analysisTimeZone',
  'nullLabel',
  'displayFormat',
  'defaultSort',
  'versionNo',
  'validation',
  'audit'
] as const;

const metricSummaryKeys = [
  'metricId',
  'datasetId',
  'code',
  'name',
  'description',
  'currentPublishedVersionId',
  'enabled',
  'versionNo'
] as const;

const metricVersionKeys = [
  'versionId',
  'metricId',
  'datasetId',
  'datasetVersionId',
  'revisionNo',
  'status',
  'sourceColumn',
  'aggregation',
  'resultType',
  'displayFormat',
  'currencyOrUnit',
  'emptyValuePolicy',
  'versionNo',
  'validation',
  'audit'
] as const;

const chartSummaryKeys = [
  'chartId',
  'code',
  'name',
  'description',
  'currentPublishedVersionId',
  'enabled',
  'versionNo'
] as const;

const chartVersionKeys = [
  'versionId',
  'chartId',
  'datasetVersionId',
  'revisionNo',
  'status',
  'chartType',
  'dimensions',
  'metrics',
  'sort',
  'style',
  'topN',
  'versionNo',
  'validation',
  'audit'
] as const;

const dashboardSummaryKeys = [
  'dashboardId',
  'code',
  'name',
  'description',
  'currentPublishedVersionId',
  'enabled',
  'isDefault',
  'displayOrder',
  'versionNo'
] as const;

const dashboardVersionKeys = [
  'versionId',
  'dashboardId',
  'revisionNo',
  'status',
  'title',
  'subtitle',
  'description',
  'viewPermissionCode',
  'gridColumns',
  'rowHeight',
  'gridGap',
  'rendererType',
  'rendererKey',
  'rendererConfig',
  'widgets',
  'filters',
  'filterBindings',
  'versionNo',
  'validation',
  'audit'
] as const;

const dashboardShareLinkKeys = [
  'shareLinkId',
  'shareToken',
  'scenario',
  'resourceType',
  'resourceCode',
  'resourceVersionId',
  'resourceRevision',
  'expiresAt',
  'versionNo',
  'extensionPayload'
] as const;

const publishedQueryKeys = [
  'queryId',
  'queryCode',
  'queryVersionId',
  'queryVersionDigest',
  'dataSourceId',
  'dataSourceVersionId',
  'dataScopeResourceCode',
  'dataScopeEnforcement',
  'parameterSchemaSnapshot',
  'outputSchemaSnapshot',
  'maxRows',
  'queryTimeoutSeconds'
] as const;

export async function listDatasets(query: BiDatasetListQuery): Promise<PageResult<BiDatasetSummary>> {
  return parsePageResult(
    await requestJson<unknown>(`/bi/datasets?${resourceListParams(query).toString()}`),
    parseDatasetSummary
  );
}

export async function createDataset(payload: CreateDatasetPayload): Promise<BiDatasetVersion> {
  return parseDatasetVersion(await post('/bi/datasets', datasetDraftBody(payload, true)));
}

export async function getDataset(datasetId: BiId): Promise<BiDatasetSummary> {
  return parseDatasetSummary(await requestJson<unknown>(`/bi/datasets/${pathSegment(validateInternalId(datasetId))}`));
}

export async function updateDatasetMetadata(datasetId: BiId, payload: BiMetadataPayload): Promise<void> {
  await put(`/bi/datasets/${pathSegment(validateInternalId(datasetId))}`, payload);
}

export async function enableDataset(datasetId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await post(`/bi/datasets/${pathSegment(validateInternalId(datasetId))}/enable`, expectedVersionBody(expectedVersionNo));
}

export async function disableDataset(datasetId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await post(`/bi/datasets/${pathSegment(validateInternalId(datasetId))}/disable`, expectedVersionBody(expectedVersionNo));
}

export async function createDatasetDraft(datasetId: BiId): Promise<BiDatasetVersion> {
  return parseDatasetVersion(await post(`/bi/datasets/${pathSegment(validateInternalId(datasetId))}/drafts`));
}

export async function getDatasetVersion(versionId: BiId): Promise<BiDatasetVersion> {
  return parseDatasetVersion(await requestJson<unknown>(`/bi/dataset-versions/${pathSegment(validateInternalId(versionId))}`));
}

export async function updateDatasetDraft(
  versionId: BiId,
  payload: UpdateDatasetDraftPayload
): Promise<BiDatasetVersion> {
  return parseDatasetVersion(await put(`/bi/dataset-versions/${pathSegment(validateInternalId(versionId))}`, datasetDraftBody(payload, false)));
}

export async function validateDatasetVersion(versionId: BiId, expectedVersionNo: BiVersionNo): Promise<BiValidationResult> {
  return parseValidationResult(await post(
    `/bi/dataset-versions/${pathSegment(validateInternalId(versionId))}/validate`,
    expectedVersionBody(expectedVersionNo)
  ));
}

export async function previewDatasetVersion(
  versionId: BiId,
  payload: BiDatasetPreviewRequest
): Promise<BiDatasetQueryResult> {
  return parseDatasetQueryResult(await post(`/bi/dataset-versions/${pathSegment(validateInternalId(versionId))}/preview`, payload));
}

export async function previewPublishedDatasetVersion(
  versionId: BiId,
  payload: BiDatasetPreviewRequest
): Promise<BiDatasetQueryResult> {
  return parseDatasetQueryResult(await post(`/bi/published-dataset-versions/${pathSegment(validateInternalId(versionId))}/preview`, payload));
}

export async function publishDatasetVersion(
  versionId: BiId,
  payload: BiExpectedVersionPayload & { expectedDatasetVersionNo: BiVersionNo }
): Promise<BiDatasetVersion> {
  return parseDatasetVersion(await post(`/bi/dataset-versions/${pathSegment(validateInternalId(versionId))}/publish`, payload));
}

export async function discardDatasetDraft(versionId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await deleteDraft(`/bi/dataset-versions/${pathSegment(validateInternalId(versionId))}`, expectedVersionNo);
}

export async function listPublishedQueryCatalog(): Promise<BiPublishedQuery[]> {
  return parseArray(
    await requestJson<unknown>('/bi/published-query-catalog'),
    parsePublishedQuery,
    'Invalid BI published query'
  );
}

export async function listDimensions(query: BiDimensionListQuery): Promise<PageResult<BiDimensionSummary>> {
  return parsePageResult(
    await requestJson<unknown>(`/bi/dimensions?${resourceListParams(query, { datasetId: query.datasetId }).toString()}`),
    parseDimensionSummary
  );
}

export async function createDimension(payload: CreateDimensionPayload): Promise<BiDimensionVersion> {
  return parseDimensionVersion(await post('/bi/dimensions', dimensionDraftBody(payload, true)));
}

export async function getDimension(dimensionId: BiId): Promise<BiDimensionSummary> {
  return parseDimensionSummary(await requestJson<unknown>(`/bi/dimensions/${pathSegment(validateInternalId(dimensionId))}`));
}

export async function updateDimensionMetadata(dimensionId: BiId, payload: BiMetadataPayload): Promise<void> {
  await put(`/bi/dimensions/${pathSegment(validateInternalId(dimensionId))}`, payload);
}

export async function enableDimension(dimensionId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await post(`/bi/dimensions/${pathSegment(validateInternalId(dimensionId))}/enable`, expectedVersionBody(expectedVersionNo));
}

export async function disableDimension(dimensionId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await post(`/bi/dimensions/${pathSegment(validateInternalId(dimensionId))}/disable`, expectedVersionBody(expectedVersionNo));
}

export async function createDimensionDraft(dimensionId: BiId): Promise<BiDimensionVersion> {
  return parseDimensionVersion(await post(`/bi/dimensions/${pathSegment(validateInternalId(dimensionId))}/drafts`));
}

export async function getDimensionVersion(versionId: BiId): Promise<BiDimensionVersion> {
  return parseDimensionVersion(await requestJson<unknown>(`/bi/dimension-versions/${pathSegment(validateInternalId(versionId))}`));
}

export async function updateDimensionDraft(
  versionId: BiId,
  payload: UpdateDimensionDraftPayload
): Promise<BiDimensionVersion> {
  return parseDimensionVersion(await put(`/bi/dimension-versions/${pathSegment(validateInternalId(versionId))}`, dimensionDraftBody(payload, false)));
}

export async function validateDimensionVersion(versionId: BiId, expectedVersionNo: BiVersionNo): Promise<BiValidationResult> {
  return parseValidationResult(await post(
    `/bi/dimension-versions/${pathSegment(validateInternalId(versionId))}/validate`,
    expectedVersionBody(expectedVersionNo)
  ));
}

export async function publishDimensionVersion(
  versionId: BiId,
  payload: BiExpectedVersionPayload & { expectedDimensionVersionNo: BiVersionNo }
): Promise<BiDimensionVersion> {
  return parseDimensionVersion(await post(`/bi/dimension-versions/${pathSegment(validateInternalId(versionId))}/publish`, payload));
}

export async function discardDimensionDraft(versionId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await deleteDraft(`/bi/dimension-versions/${pathSegment(validateInternalId(versionId))}`, expectedVersionNo);
}

export async function listMetrics(query: BiMetricListQuery): Promise<PageResult<BiMetricSummary>> {
  return parsePageResult(
    await requestJson<unknown>(`/bi/metrics?${resourceListParams(query, { datasetId: query.datasetId }).toString()}`),
    parseMetricSummary
  );
}

export async function createMetric(payload: CreateMetricPayload): Promise<BiMetricVersion> {
  return parseMetricVersion(await post('/bi/metrics', metricDraftBody(payload, true)));
}

export async function getMetric(metricId: BiId): Promise<BiMetricSummary> {
  return parseMetricSummary(await requestJson<unknown>(`/bi/metrics/${pathSegment(validateInternalId(metricId))}`));
}

export async function updateMetricMetadata(metricId: BiId, payload: BiMetadataPayload): Promise<void> {
  await put(`/bi/metrics/${pathSegment(validateInternalId(metricId))}`, payload);
}

export async function enableMetric(metricId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await post(`/bi/metrics/${pathSegment(validateInternalId(metricId))}/enable`, expectedVersionBody(expectedVersionNo));
}

export async function disableMetric(metricId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await post(`/bi/metrics/${pathSegment(validateInternalId(metricId))}/disable`, expectedVersionBody(expectedVersionNo));
}

export async function createMetricDraft(metricId: BiId): Promise<BiMetricVersion> {
  return parseMetricVersion(await post(`/bi/metrics/${pathSegment(validateInternalId(metricId))}/drafts`));
}

export async function getMetricVersion(versionId: BiId): Promise<BiMetricVersion> {
  return parseMetricVersion(await requestJson<unknown>(`/bi/metric-versions/${pathSegment(validateInternalId(versionId))}`));
}

export async function updateMetricDraft(versionId: BiId, payload: UpdateMetricDraftPayload): Promise<BiMetricVersion> {
  return parseMetricVersion(await put(`/bi/metric-versions/${pathSegment(validateInternalId(versionId))}`, metricDraftBody(payload, false)));
}

export async function validateMetricVersion(versionId: BiId, expectedVersionNo: BiVersionNo): Promise<BiValidationResult> {
  return parseValidationResult(await post(
    `/bi/metric-versions/${pathSegment(validateInternalId(versionId))}/validate`,
    expectedVersionBody(expectedVersionNo)
  ));
}

export async function publishMetricVersion(
  versionId: BiId,
  payload: BiExpectedVersionPayload & { expectedMetricVersionNo: BiVersionNo }
): Promise<BiMetricVersion> {
  return parseMetricVersion(await post(`/bi/metric-versions/${pathSegment(validateInternalId(versionId))}/publish`, payload));
}

export async function discardMetricDraft(versionId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await deleteDraft(`/bi/metric-versions/${pathSegment(validateInternalId(versionId))}`, expectedVersionNo);
}

export async function listCharts(query: BiChartListQuery): Promise<PageResult<BiChartSummary>> {
  return parsePageResult(
    await requestJson<unknown>(`/bi/charts?${resourceListParams(query).toString()}`),
    parseChartSummary
  );
}

export async function createChart(payload: CreateChartPayload): Promise<BiChartVersion> {
  return parseChartVersion(await post('/bi/charts', chartDraftBody(payload, true)));
}

export async function getChart(chartId: BiId): Promise<BiChartSummary> {
  return parseChartSummary(await requestJson<unknown>(`/bi/charts/${pathSegment(validateInternalId(chartId))}`));
}

export async function updateChartMetadata(chartId: BiId, payload: BiMetadataPayload): Promise<void> {
  await put(`/bi/charts/${pathSegment(validateInternalId(chartId))}`, payload);
}

export async function enableChart(chartId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await post(`/bi/charts/${pathSegment(validateInternalId(chartId))}/enable`, expectedVersionBody(expectedVersionNo));
}

export async function disableChart(chartId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await post(`/bi/charts/${pathSegment(validateInternalId(chartId))}/disable`, expectedVersionBody(expectedVersionNo));
}

export async function createChartDraft(chartId: BiId): Promise<BiChartVersion> {
  return parseChartVersion(await post(`/bi/charts/${pathSegment(validateInternalId(chartId))}/drafts`));
}

export async function getChartVersion(versionId: BiId): Promise<BiChartVersion> {
  return parseChartVersion(await requestJson<unknown>(`/bi/chart-versions/${pathSegment(validateInternalId(versionId))}`));
}

export async function updateChartDraft(versionId: BiId, payload: UpdateChartDraftPayload): Promise<BiChartVersion> {
  return parseChartVersion(await put(`/bi/chart-versions/${pathSegment(validateInternalId(versionId))}`, chartDraftBody(payload, false)));
}

export async function validateChartVersion(versionId: BiId, expectedVersionNo: BiVersionNo): Promise<BiValidationResult> {
  return parseValidationResult(await post(
    `/bi/chart-versions/${pathSegment(validateInternalId(versionId))}/validate`,
    expectedVersionBody(expectedVersionNo)
  ));
}

export async function previewChartVersion(versionId: BiId, payload: BiChartPreviewRequest): Promise<BiChartData> {
  return parseChartData(await post(`/bi/chart-versions/${pathSegment(validateInternalId(versionId))}/preview`, chartPreviewBody(payload)));
}

export async function publishChartVersion(
  versionId: BiId,
  payload: BiExpectedVersionPayload & { expectedChartVersionNo: BiVersionNo }
): Promise<BiChartVersion> {
  return parseChartVersion(await post(`/bi/chart-versions/${pathSegment(validateInternalId(versionId))}/publish`, payload));
}

export async function discardChartDraft(versionId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await deleteDraft(`/bi/chart-versions/${pathSegment(validateInternalId(versionId))}`, expectedVersionNo);
}

export async function listDashboards(query: BiDashboardListQuery): Promise<PageResult<BiDashboardSummary>> {
  return parsePageResult(
    await requestJson<unknown>(`/bi/dashboards?${resourceListParams(query).toString()}`),
    parseDashboardSummary
  );
}

export async function createDashboard(payload: CreateDashboardPayload): Promise<BiDashboardVersion> {
  return parseDashboardVersion(await post('/bi/dashboards', dashboardDraftBody(payload, true)));
}

export async function getDashboard(dashboardId: BiId): Promise<BiDashboardSummary> {
  return parseDashboardSummary(await requestJson<unknown>(`/bi/dashboards/${pathSegment(validateInternalId(dashboardId))}`));
}

export async function updateDashboardMetadata(dashboardId: BiId, payload: BiMetadataPayload): Promise<void> {
  await put(`/bi/dashboards/${pathSegment(validateInternalId(dashboardId))}`, payload);
}

export async function updateDashboardNavigation(
  dashboardId: BiId,
  payload: UpdateDashboardNavigationPayload
): Promise<void> {
  await put(`/bi/dashboards/${pathSegment(validateInternalId(dashboardId))}/navigation`, payload);
}

export async function enableDashboard(dashboardId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await post(`/bi/dashboards/${pathSegment(validateInternalId(dashboardId))}/enable`, expectedVersionBody(expectedVersionNo));
}

export async function disableDashboard(dashboardId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await post(`/bi/dashboards/${pathSegment(validateInternalId(dashboardId))}/disable`, expectedVersionBody(expectedVersionNo));
}

export async function createDashboardDraft(dashboardId: BiId): Promise<BiDashboardVersion> {
  return parseDashboardVersion(await post(`/bi/dashboards/${pathSegment(validateInternalId(dashboardId))}/drafts`));
}

export async function getDashboardVersion(versionId: BiId): Promise<BiDashboardVersion> {
  return parseDashboardVersion(await requestJson<unknown>(`/bi/dashboard-versions/${pathSegment(validateInternalId(versionId))}`));
}

export async function updateDashboardDraft(
  versionId: BiId,
  payload: UpdateDashboardDraftPayload
): Promise<BiDashboardVersion> {
  return parseDashboardVersion(await put(`/bi/dashboard-versions/${pathSegment(validateInternalId(versionId))}`, dashboardDraftBody(payload, false)));
}

export async function validateDashboardVersion(versionId: BiId, expectedVersionNo: BiVersionNo): Promise<BiValidationResult> {
  return parseValidationResult(await post(
    `/bi/dashboard-versions/${pathSegment(validateInternalId(versionId))}/validate`,
    expectedVersionBody(expectedVersionNo)
  ));
}

export async function previewDashboardVersion(
  versionId: BiId,
  expectedVersionNo: BiVersionNo
): Promise<BiDashboardPreview> {
  return parseDashboardPreview(await post(
    `/bi/dashboard-versions/${pathSegment(validateInternalId(versionId))}/preview`,
    expectedVersionBody(expectedVersionNo)
  ));
}

export async function publishDashboardVersion(
  versionId: BiId,
  payload: BiExpectedVersionPayload & { expectedDashboardVersionNo: BiVersionNo }
): Promise<BiDashboardVersion> {
  return parseDashboardVersion(await post(`/bi/dashboard-versions/${pathSegment(validateInternalId(versionId))}/publish`, payload));
}

export async function discardDashboardDraft(versionId: BiId, expectedVersionNo: BiVersionNo): Promise<void> {
  await deleteDraft(`/bi/dashboard-versions/${pathSegment(validateInternalId(versionId))}`, expectedVersionNo);
}

export async function listPublishedDashboards(): Promise<BiDashboardDefinition[]> {
  return parseArray(
    await requestJson<unknown>('/bi/dashboards/published'),
    parseDashboardDefinition,
    'Invalid BI dashboard definition'
  );
}

export async function getPublishedDashboard(dashboardCode: string): Promise<BiDashboardDefinition> {
  return parseDashboardDefinition(await requestJson<unknown>(`/bi/dashboards/${pathSegment(dashboardCode)}/published`));
}

export async function queryPublishedDashboard(
  dashboardCode: string,
  request: BiDashboardQueryRequest
): Promise<BiDashboardQueryResult> {
  return parseDashboardQueryResult(await post(
    `/bi/dashboards/${pathSegment(dashboardCode)}/query`,
    dashboardQueryBody(request)
  ));
}

export async function createDashboardShareLink(
  dashboardCode: string,
  request: { expectedRevision: number; expiresAt?: string }
): Promise<BiDashboardShareLink> {
  return parseDashboardShareLink(await post(
    `/bi/dashboards/${pathSegment(dashboardCode)}/share-links`,
    compactObject({
      expectedRevision: request.expectedRevision,
      expiresAt: request.expiresAt
    })
  ));
}

export async function getSharedDashboard(shareToken: string): Promise<BiDashboardDefinition> {
  return parseDashboardDefinition(await requestJson<unknown>(
    `/public/share-links/${pathSegment(shareToken)}/bi-dashboard`
  ));
}

export async function querySharedDashboard(
  shareToken: string,
  request: BiDashboardQueryRequest
): Promise<BiDashboardQueryResult> {
  return parseDashboardQueryResult(await post(
    `/public/share-links/${pathSegment(shareToken)}/bi-dashboard/query`,
    compactObject({ filters: request.filters, widgetKeys: request.widgetKeys, forceRefresh: request.forceRefresh ?? false })
  ));
}

export async function exportDashboardCsv(
  dashboardCode: string,
  request: BiCsvExportRequest
): Promise<BiExportFileReference> {
  return parseExportFileReference(await post(
    `/bi/dashboards/${pathSegment(dashboardCode)}/exports/csv`,
    dashboardQueryBody(request)
  ));
}

export async function authorizeDashboardPng(
  dashboardCode: string,
  expectedRevision: number
): Promise<BiPngAuthorization> {
  return parsePngAuthorization(await post(
    `/bi/dashboards/${pathSegment(dashboardCode)}/exports/png-authorizations`,
    { expectedRevision }
  ));
}

function resourceListParams(
  query: { pageNo: number; pageSize: number; keyword?: string; enabled?: boolean; versionStatus?: BiVersionStatus },
  extra: { datasetId?: BiId } = {}
) {
  const params = toPageQuerySearchParams(query);
  appendOptionalId(params, 'datasetId', extra.datasetId);
  setOptionalTextParam(params, 'keyword', query.keyword);
  if (query.enabled !== undefined) {
    params.set('enabled', String(query.enabled));
  }
  if (query.versionStatus !== undefined) {
    params.set('versionStatus', query.versionStatus);
  }
  return params;
}

function appendOptionalId(params: URLSearchParams, key: string, value?: BiId) {
  if (value !== undefined) {
    params.set(key, value);
  }
}

function post(path: string, payload?: unknown) {
  return requestJson<unknown>(path, {
    method: 'POST',
    ...(payload === undefined ? {} : { body: JSON.stringify(payload) })
  });
}

function put(path: string, payload: unknown) {
  return requestJson<unknown>(path, {
    method: 'PUT',
    body: JSON.stringify(payload)
  });
}

function deleteDraft(path: string, expectedVersionNo: BiVersionNo) {
  return requestJson<unknown>(`${path}?expectedVersionNo=${encodeURIComponent(expectedVersionNo)}`, {
    method: 'DELETE'
  });
}

function pathSegment(value: string) {
  return encodeURIComponent(value);
}

function expectedVersionBody(expectedVersionNo: BiVersionNo) {
  return { expectedVersionNo };
}

function datasetDraftBody(payload: CreateDatasetPayload | UpdateDatasetDraftPayload, includeIdentity: boolean) {
  return {
    ...(includeIdentity ? {} : pickExpectedVersion(payload)),
    queryVersionId: payload.queryVersionId,
    bindings: payload.bindings.map(datasetParameterBindingBody),
    maxRows: payload.maxRows,
    queryTimeoutSeconds: payload.queryTimeoutSeconds,
    cacheTtlSeconds: payload.cacheTtlSeconds,
    ...(includeIdentity ? {
      code: (payload as CreateDatasetPayload).code,
      name: (payload as CreateDatasetPayload).name,
      description: (payload as CreateDatasetPayload).description
    } : {})
  };
}

function datasetParameterBindingBody(binding: DatasetParameterBinding) {
  const required = binding.required ?? false;
  if (binding.type === 'FIXED') {
    return compactObject({
      parameterName: binding.name,
      bindingType: binding.type,
      fixedValue: datasetBindingScalarBody(binding.value, binding.scalarType),
      required
    });
  }
  return compactObject({
    parameterName: binding.name,
    bindingType: binding.type,
    viewerFilterKey: binding.viewerFilterKey ?? binding.name,
    required,
    defaultValue: binding.value == null ? undefined : datasetBindingScalarBody(binding.value, binding.scalarType)
  });
}

function datasetBindingScalarBody(value: BiScalar, type?: DatasetParameterBinding['scalarType']) {
  if (value === null) return { type: 'NULL', value: null };
  if (value === undefined) return undefined;
  if (type) return { type, value };
  if (typeof value === 'boolean') {
    return { type: 'BOOLEAN', value };
  }
  if (typeof value === 'number') {
    return { type: Number.isInteger(value) ? 'INTEGER' : 'DECIMAL', value };
  }
  return { type: 'STRING', value };
}

function dimensionDraftBody(payload: CreateDimensionPayload | UpdateDimensionDraftPayload, includeIdentity: boolean) {
  return compactObject({
    ...(includeIdentity ? {} : pickExpectedVersion(payload)),
    ...(includeIdentity ? {
      code: payload.code,
      name: payload.name,
      description: payload.description
    } : {}),
    ...(includeIdentity ? { datasetId: payload.datasetId } : {}),
    sourceColumn: payload.sourceColumn,
    valueType: payload.valueType,
    semanticType: payload.semanticType,
    temporalSemantics: payload.temporalSemantics,
    timeGranularities: payload.timeGranularities,
    allowedFilterOperators: payload.filterOperators,
    nullLabel: payload.nullLabel,
    displayFormat: payload.displayFormat,
    defaultSort: payload.defaultSort,
    analysisTimeZone: payload.analysisTimeZone
  });
}

function metricDraftBody(payload: CreateMetricPayload | UpdateMetricDraftPayload, includeIdentity: boolean) {
  return compactObject({
    ...(includeIdentity ? {} : pickExpectedVersion(payload)),
    ...(includeIdentity ? {
      code: payload.code,
      name: payload.name,
      description: payload.description
    } : {}),
    ...(includeIdentity ? { datasetId: payload.datasetId } : {}),
    sourceColumn: payload.sourceColumn,
    aggregation: payload.aggregation,
    resultType: payload.resultType,
    displayFormat: payload.displayFormat,
    currencyOrUnit: payload.currencyOrUnit,
    emptyValuePolicy: payload.emptyValuePolicy
  });
}

function chartDraftBody(payload: CreateChartPayload | UpdateChartDraftPayload, includeIdentity: boolean) {
  return compactObject({
    ...(includeIdentity ? {} : pickExpectedVersion(payload)),
    ...(includeIdentity ? {
      code: payload.code,
      name: payload.name,
      description: payload.description
    } : {}),
    datasetVersionId: payload.datasetVersionId,
    chartType: payload.chartType,
    dimensions: payload.dimensions.map(({ dimensionVersionId, role, timeGranularity }) => compactObject({ dimensionVersionId, role, timeGranularity })),
    metrics: payload.metrics.map(({ metricVersionId, role }) => ({ metricVersionId, role })),
    style: payload.style,
    sort: payload.sort,
    topN: payload.topN
  });
}

function dashboardDraftBody(payload: CreateDashboardPayload | UpdateDashboardDraftPayload, includeIdentity: boolean) {
  return compactObject({
    ...(includeIdentity ? {} : pickExpectedVersion(payload)),
    ...(includeIdentity ? {
      code: payload.code,
      name: payload.name,
      description: payload.description
    } : {}),
    title: payload.title,
    subtitle: payload.subtitle,
    ...(includeIdentity ? { versionDescription: payload.versionDescription } : { description: payload.versionDescription }),
    viewPermissionCode: payload.viewPermissionCode,
    layout: { columns: payload.layout.gridColumns, rowHeight: payload.layout.rowHeight, gap: payload.layout.gridGap },
    ...dashboardRendererBody(payload.renderer),
    widgets: payload.widgets.map(({ widgetKey, chartVersionId, x, y, w, h, minW, minH, titleOverride, visible, refreshSeconds }) => compactObject({
      widgetKey, chartVersionId, x, y, w, h, minW: minW ?? 1, minH: minH ?? 1, titleOverride, visible: visible ?? true, refreshSeconds
    })),
    filters: payload.filters.map(({ filterKey, label, valueType, operator, required, defaultValue }) => compactObject({
      filterKey, label, valueType, operator, required,
      defaultValue: defaultValue == null ? undefined : { type: valueType === 'DATETIME' ? 'INSTANT' : valueType, value: defaultValue }
    })),
    filterBindings: payload.filterBindings.map(({ filterKey, widgetKey, chartVersionId, dimensionVersionId, queryParameterName }) => compactObject({
      filterKey, widgetKey, chartVersionId, dimensionVersionId, queryParameterName
    }))
  });
}

function dashboardRendererBody(renderer: BiDashboardRendererSpec | undefined) {
  if (!renderer) {
    return {};
  }
  return compactObject({
    rendererType: renderer.rendererType,
    rendererKey: renderer.rendererType === 'CUSTOM' ? renderer.rendererKey : undefined,
    rendererConfig: renderer.rendererConfig
  });
}

function dashboardQueryBody(request: BiDashboardQueryRequest) {
  return compactObject({
    expectedRevision: request.expectedRevision,
    filters: request.filters,
    widgetKeys: request.widgetKeys,
    forceRefresh: request.forceRefresh
  });
}

function chartPreviewBody(request: BiChartPreviewRequest) {
  return {
    expectedVersionNo: request.expectedVersionNo,
    filters: request.filters,
    result: datasetQueryResultBody(request.result)
  };
}

function datasetQueryResultBody(result: BiDatasetQueryResult) {
  return { columns: result.columns, rows: result.rows, refreshedAt: text(result.refreshedAt, 'Invalid BI dataset query result') };
}

function pickExpectedVersion(payload: unknown) {
  if (!payload || typeof payload !== 'object' || !has(payload as RawRecord, 'expectedVersionNo')) {
    return {};
  }
  const expectedVersionNo = (payload as Partial<BiExpectedVersionPayload>).expectedVersionNo;
  return expectedVersionNo === undefined ? {} : { expectedVersionNo };
}

function compactObject<T extends RawRecord>(value: T) {
  return Object.fromEntries(Object.entries(value).filter(([, item]) => item !== undefined));
}

function parseDatasetSummary(value: unknown): BiDatasetSummary {
  const raw = object(value, 'Invalid BI dataset', datasetSummaryKeys);
  return {
    datasetId: id(raw.datasetId, 'Invalid BI dataset'),
    code: text(raw.code, 'Invalid BI dataset'),
    name: text(raw.name, 'Invalid BI dataset'),
    description: optionalText(raw.description, 'Invalid BI dataset'),
    currentPublishedVersionId: optionalId(raw.currentPublishedVersionId, 'Invalid BI dataset'),
    enabled: booleanValue(raw.enabled, 'Invalid BI dataset'),
    createdBy: optionalId(raw.createdBy, 'Invalid BI dataset'),
    updatedBy: optionalId(raw.updatedBy, 'Invalid BI dataset'),
    versionNo: versionNo(raw.versionNo, 'Invalid BI dataset')
  };
}

function parseDatasetVersion(value: unknown): BiDatasetVersion {
  const raw = object(value, 'Invalid BI dataset version', datasetVersionKeys);
  return {
    versionId: id(raw.versionId, 'Invalid BI dataset version'),
    datasetId: id(raw.datasetId, 'Invalid BI dataset version'),
    revisionNo: positiveInteger(raw.revisionNo, 'Invalid BI dataset version'),
    status: enumValue(raw.status, biVersionStatuses, 'Invalid BI dataset version'),
    queryVersionId: id(raw.queryVersionId, 'Invalid BI dataset version'),
    parameterSchemaSnapshot: optionalText(raw.parameterSchemaSnapshot, 'Invalid BI dataset version'),
    outputSchemaSnapshot: optionalText(raw.outputSchemaSnapshot, 'Invalid BI dataset version'),
    bindings: raw.bindings === undefined
      ? undefined
      : parseArray(raw.bindings, parseDatasetParameterBinding, 'Invalid BI dataset version'),
    maxRows: positiveInteger(raw.maxRows, 'Invalid BI dataset version'),
    queryTimeoutSeconds: positiveInteger(raw.queryTimeoutSeconds, 'Invalid BI dataset version'),
    cacheTtlSeconds: nonNegativeInteger(raw.cacheTtlSeconds, 'Invalid BI dataset version'),
    versionNo: versionNo(raw.versionNo, 'Invalid BI dataset version'),
    validation: optionalValidationResult(raw.validation, 'Invalid BI dataset version')
  };
}

function parsePublishedQuery(value: unknown): BiPublishedQuery {
  const raw = object(value, 'Invalid BI published query', publishedQueryKeys);
  return {
    queryId: id(raw.queryId, 'Invalid BI published query'),
    queryCode: text(raw.queryCode, 'Invalid BI published query'),
    queryVersionId: id(raw.queryVersionId, 'Invalid BI published query'),
    queryVersionDigest: text(raw.queryVersionDigest, 'Invalid BI published query'),
    dataSourceId: id(raw.dataSourceId, 'Invalid BI published query'),
    dataSourceVersionId: id(raw.dataSourceVersionId, 'Invalid BI published query'),
    dataScopeResourceCode: text(raw.dataScopeResourceCode, 'Invalid BI published query'),
    dataScopeEnforcement: enumValue(
      raw.dataScopeEnforcement,
      biDataScopeEnforcements,
      'Invalid BI published query'
    ),
    parameterSchemaSnapshot: optionalText(raw.parameterSchemaSnapshot, 'Invalid BI published query'),
    outputSchemaSnapshot: optionalText(raw.outputSchemaSnapshot, 'Invalid BI published query'),
    maxRows: positiveInteger(raw.maxRows, 'Invalid BI published query'),
    queryTimeoutSeconds: positiveInteger(raw.queryTimeoutSeconds, 'Invalid BI published query')
  };
}

function parseDatasetParameterBinding(value: unknown) {
  const raw = object(value, 'Invalid BI dataset version', [
    'name',
    'type',
    'value',
    'viewerFilterKey',
    'required'
  ]);
  const bindingType = enumValue(raw.type, ['FIXED', 'VIEWER_FILTER'] as const, 'Invalid BI dataset version');
  return {
    name: text(raw.name, 'Invalid BI dataset version'),
    type: bindingType,
    value: scalar(raw.value, 'Invalid BI dataset version'),
    viewerFilterKey: optionalText(raw.viewerFilterKey, 'Invalid BI dataset version'),
    required: raw.required === undefined ? undefined : booleanValue(raw.required, 'Invalid BI dataset version')
  };
}

function parseDimensionSummary(value: unknown): BiDimensionSummary {
  const raw = object(value, 'Invalid BI dimension', dimensionSummaryKeys);
  return {
    dimensionId: id(raw.dimensionId, 'Invalid BI dimension'),
    datasetId: id(raw.datasetId, 'Invalid BI dimension'),
    code: text(raw.code, 'Invalid BI dimension'),
    name: text(raw.name, 'Invalid BI dimension'),
    description: optionalText(raw.description, 'Invalid BI dimension'),
    currentPublishedVersionId: optionalId(raw.currentPublishedVersionId, 'Invalid BI dimension'),
    enabled: booleanValue(raw.enabled, 'Invalid BI dimension'),
    versionNo: versionNo(raw.versionNo, 'Invalid BI dimension')
  };
}

function parseDimensionVersion(value: unknown): BiDimensionVersion {
  const raw = object(value, 'Invalid BI dimension version', dimensionVersionKeys);
  return {
    versionId: id(raw.versionId, 'Invalid BI dimension version'),
    dimensionId: id(raw.dimensionId, 'Invalid BI dimension version'),
    datasetId: id(raw.datasetId, 'Invalid BI dimension version'),
    datasetVersionId: id(raw.datasetVersionId, 'Invalid BI dimension version'),
    revisionNo: positiveInteger(raw.revisionNo, 'Invalid BI dimension version'),
    status: enumValue(raw.status, biVersionStatuses, 'Invalid BI dimension version'),
    sourceColumn: text(raw.sourceColumn, 'Invalid BI dimension version'),
    valueType: enumValue(raw.valueType, biScalarTypes, 'Invalid BI dimension version'),
    semanticType: enumValue(raw.semanticType, biDimensionSemanticTypes, 'Invalid BI dimension version'),
    temporalSemantics: optionalText(raw.temporalSemantics, 'Invalid BI dimension version'),
    timeGranularities: raw.timeGranularities === undefined
      ? undefined
      : parseArray(raw.timeGranularities, (item) =>
          enumValue(item, biTimeGranularities, 'Invalid BI dimension version'), 'Invalid BI dimension version'),
    filterOperators: raw.filterOperators === undefined
      ? undefined
      : parseArray(raw.filterOperators, (item) =>
          enumValue(item, biFilterOperators, 'Invalid BI dimension version'), 'Invalid BI dimension version'),
    analysisTimeZone: optionalText(raw.analysisTimeZone, 'Invalid BI dimension version'),
    versionNo: versionNo(raw.versionNo, 'Invalid BI dimension version'),
    ...(raw.nullLabel === undefined ? {} : { nullLabel: optionalText(raw.nullLabel, 'Invalid BI dimension version') }),
    ...(raw.displayFormat === undefined
      ? {}
      : { displayFormat: optionalText(raw.displayFormat, 'Invalid BI dimension version') }),
    ...(raw.defaultSort === undefined
      ? {}
      : { defaultSort: optionalText(raw.defaultSort, 'Invalid BI dimension version') }),
    validation: optionalValidationResult(raw.validation, 'Invalid BI dimension version')
  };
}

function parseMetricSummary(value: unknown): BiMetricSummary {
  const raw = object(value, 'Invalid BI metric', metricSummaryKeys);
  return {
    metricId: id(raw.metricId, 'Invalid BI metric'),
    datasetId: id(raw.datasetId, 'Invalid BI metric'),
    code: text(raw.code, 'Invalid BI metric'),
    name: text(raw.name, 'Invalid BI metric'),
    description: optionalText(raw.description, 'Invalid BI metric'),
    currentPublishedVersionId: optionalId(raw.currentPublishedVersionId, 'Invalid BI metric'),
    enabled: booleanValue(raw.enabled, 'Invalid BI metric'),
    versionNo: versionNo(raw.versionNo, 'Invalid BI metric')
  };
}

function parseMetricVersion(value: unknown): BiMetricVersion {
  const raw = object(value, 'Invalid BI metric version', metricVersionKeys);
  return {
    versionId: id(raw.versionId, 'Invalid BI metric version'),
    metricId: id(raw.metricId, 'Invalid BI metric version'),
    datasetId: id(raw.datasetId, 'Invalid BI metric version'),
    datasetVersionId: id(raw.datasetVersionId, 'Invalid BI metric version'),
    revisionNo: positiveInteger(raw.revisionNo, 'Invalid BI metric version'),
    status: enumValue(raw.status, biVersionStatuses, 'Invalid BI metric version'),
    sourceColumn: optionalText(raw.sourceColumn, 'Invalid BI metric version'),
    aggregation: enumValue(raw.aggregation, biMetricAggregations, 'Invalid BI metric version'),
    resultType: enumValue(raw.resultType, biScalarTypes, 'Invalid BI metric version'),
    ...(raw.displayFormat === undefined
      ? {}
      : { displayFormat: optionalText(raw.displayFormat, 'Invalid BI metric version') }),
    ...(raw.currencyOrUnit === undefined
      ? {}
      : { currencyOrUnit: optionalText(raw.currencyOrUnit, 'Invalid BI metric version') }),
    emptyValuePolicy: raw.emptyValuePolicy === undefined
      ? undefined
      : enumValue(raw.emptyValuePolicy, biMetricEmptyValuePolicies, 'Invalid BI metric version'),
    versionNo: versionNo(raw.versionNo, 'Invalid BI metric version'),
    validation: optionalValidationResult(raw.validation, 'Invalid BI metric version')
  };
}

function parseChartSummary(value: unknown): BiChartSummary {
  const raw = object(value, 'Invalid BI chart', chartSummaryKeys);
  return {
    chartId: id(raw.chartId, 'Invalid BI chart'),
    code: text(raw.code, 'Invalid BI chart'),
    name: text(raw.name, 'Invalid BI chart'),
    description: optionalText(raw.description, 'Invalid BI chart'),
    currentPublishedVersionId: optionalId(raw.currentPublishedVersionId, 'Invalid BI chart'),
    enabled: booleanValue(raw.enabled, 'Invalid BI chart'),
    versionNo: versionNo(raw.versionNo, 'Invalid BI chart')
  };
}

function parseChartVersion(value: unknown): BiChartVersion {
  const raw = object(value, 'Invalid BI chart version', chartVersionKeys);
  return {
    versionId: id(raw.versionId, 'Invalid BI chart version'),
    chartId: id(raw.chartId, 'Invalid BI chart version'),
    datasetVersionId: id(raw.datasetVersionId, 'Invalid BI chart version'),
    revisionNo: positiveInteger(raw.revisionNo, 'Invalid BI chart version'),
    status: enumValue(raw.status, biVersionStatuses, 'Invalid BI chart version'),
    chartType: enumValue(raw.chartType, biChartTypes, 'Invalid BI chart version'),
    dimensions: raw.dimensions === undefined
      ? []
      : parseArray(raw.dimensions, parseChartDimensionBinding, 'Invalid BI chart version'),
    metrics: raw.metrics === undefined
      ? []
      : parseArray(raw.metrics, parseChartMetricBinding, 'Invalid BI chart version'),
    sort: raw.sort == null ? undefined : parseChartSort(raw.sort),
    style: raw.style == null ? undefined : parseLooseObject(raw.style, 'Invalid BI chart version'),
    topN: raw.topN == null ? undefined : positiveInteger(raw.topN, 'Invalid BI chart version'),
    versionNo: versionNo(raw.versionNo, 'Invalid BI chart version'),
    validation: optionalValidationResult(raw.validation, 'Invalid BI chart version')
  };
}

function parseDashboardSummary(value: unknown): BiDashboardSummary {
  const raw = object(value, 'Invalid BI dashboard', dashboardSummaryKeys);
  return {
    dashboardId: id(raw.dashboardId, 'Invalid BI dashboard'),
    code: text(raw.code, 'Invalid BI dashboard'),
    name: text(raw.name, 'Invalid BI dashboard'),
    description: optionalText(raw.description, 'Invalid BI dashboard'),
    currentPublishedVersionId: optionalId(raw.currentPublishedVersionId, 'Invalid BI dashboard'),
    enabled: booleanValue(raw.enabled, 'Invalid BI dashboard'),
    isDefault: booleanValue(raw.isDefault, 'Invalid BI dashboard'),
    displayOrder: nonNegativeInteger(raw.displayOrder, 'Invalid BI dashboard'),
    versionNo: versionNo(raw.versionNo, 'Invalid BI dashboard')
  };
}

function parseDashboardVersion(value: unknown): BiDashboardVersion {
  const raw = object(value, 'Invalid BI dashboard version', dashboardVersionKeys);
  return {
    versionId: id(raw.versionId, 'Invalid BI dashboard version'),
    dashboardId: id(raw.dashboardId, 'Invalid BI dashboard version'),
    revisionNo: positiveInteger(raw.revisionNo, 'Invalid BI dashboard version'),
    status: enumValue(raw.status, biVersionStatuses, 'Invalid BI dashboard version'),
    title: text(raw.title, 'Invalid BI dashboard version'),
    subtitle: optionalText(raw.subtitle, 'Invalid BI dashboard version'),
    description: optionalText(raw.description, 'Invalid BI dashboard version'),
    viewPermissionCode: optionalText(raw.viewPermissionCode, 'Invalid BI dashboard version'),
    gridColumns: positiveInteger(raw.gridColumns, 'Invalid BI dashboard version'),
    rowHeight: positiveInteger(raw.rowHeight, 'Invalid BI dashboard version'),
    gridGap: nonNegativeInteger(raw.gridGap, 'Invalid BI dashboard version'),
    renderer: parseDashboardRenderer(raw, 'Invalid BI dashboard version'),
    widgets: raw.widgets === undefined
      ? []
      : parseArray(raw.widgets, parseDashboardWidget, 'Invalid BI dashboard version'),
    filters: raw.filters === undefined
      ? []
      : parseArray(raw.filters, parseDashboardFilter, 'Invalid BI dashboard version'),
    filterBindings: raw.filterBindings === undefined
      ? []
      : parseArray(raw.filterBindings, parseDashboardFilterBinding, 'Invalid BI dashboard version'),
    versionNo: versionNo(raw.versionNo, 'Invalid BI dashboard version'),
    validation: optionalValidationResult(raw.validation, 'Invalid BI dashboard version')
  };
}

function parseChartDimensionBinding(value: unknown) {
  const raw = object(value, 'Invalid BI chart version', [
    'dimensionVersionId',
    'role',
    'orderNo',
    'timeGranularity'
  ]);
  return {
    dimensionVersionId: id(raw.dimensionVersionId, 'Invalid BI chart version'),
    role: enumValue(raw.role, biChartDimensionRoles, 'Invalid BI chart version'),
    orderNo: nonNegativeInteger(raw.orderNo, 'Invalid BI chart version'),
    ...(raw.timeGranularity == null
      ? {}
      : { timeGranularity: enumValue(raw.timeGranularity, biTimeGranularities, 'Invalid BI chart version') })
  };
}

function parseChartMetricBinding(value: unknown) {
  const raw = object(value, 'Invalid BI chart version', [
    'metricVersionId',
    'role',
    'orderNo'
  ]);
  return {
    metricVersionId: id(raw.metricVersionId, 'Invalid BI chart version'),
    role: enumValue(raw.role, biChartMetricRoles, 'Invalid BI chart version'),
    orderNo: nonNegativeInteger(raw.orderNo, 'Invalid BI chart version')
  };
}

function parseChartSort(value: unknown) {
  const raw = object(value, 'Invalid BI chart version', [
    'target',
    'bindingOrder',
    'direction',
    'nullOrder'
  ]);
  return {
    target: enumValue(raw.target, biChartSortTargets, 'Invalid BI chart version'),
    bindingOrder: nonNegativeInteger(raw.bindingOrder, 'Invalid BI chart version'),
    direction: enumValue(raw.direction, biChartSortDirections, 'Invalid BI chart version'),
    nullOrder: enumValue(raw.nullOrder, biChartNullOrders, 'Invalid BI chart version')
  };
}

function parseDashboardPreview(value: unknown): BiDashboardPreview {
  const raw = object(value, 'Invalid BI dashboard preview', ['definition', 'validation']);
  const definition = object(raw.definition, 'Invalid BI dashboard preview');
  return {
    definition: parseDashboardVersion(definition),
    validation: parseValidationResult(raw.validation)
  };
}

function parseDashboardDefinition(value: unknown): BiDashboardDefinition {
  const raw = object(value, 'Invalid BI dashboard definition', [
    'dashboardId',
    'dashboardCode',
    'dashboardName',
    'dashboardVersionId',
    'revisionNo',
    'title',
    'gridColumns',
    'rowHeight',
    'gridGap',
    'rendererSpec',
    'widgets',
    'filters',
    'filterBindings',
    'chartsByWidgetKey',
    'isDefault',
    'displayOrder'
  ]);
  return {
    dashboardId: id(raw.dashboardId, 'Invalid BI dashboard definition'),
    dashboardCode: text(raw.dashboardCode, 'Invalid BI dashboard definition'),
    dashboardName: text(raw.dashboardName, 'Invalid BI dashboard definition'),
    dashboardVersionId: id(raw.dashboardVersionId, 'Invalid BI dashboard definition'),
    revisionNo: positiveInteger(raw.revisionNo, 'Invalid BI dashboard definition'),
    title: text(raw.title, 'Invalid BI dashboard definition'),
    layout: parseLayoutFields(raw, 'Invalid BI dashboard definition'),
    renderer: parsePublishedDashboardRenderer(raw.rendererSpec, 'Invalid BI dashboard definition'),
    widgets: parseArray(raw.widgets, parseDashboardWidget, 'Invalid BI dashboard definition'),
    filters: parseArray(raw.filters, (filter) => parseDashboardFilter(filter, true), 'Invalid BI dashboard definition'),
    filterBindings: parseArray(raw.filterBindings, parseDashboardFilterBinding, 'Invalid BI dashboard definition'),
    chartsByWidgetKey: parseDashboardChartsByWidgetKey(raw.chartsByWidgetKey, 'Invalid BI dashboard definition'),
    isDefault: booleanValue(raw.isDefault, 'Invalid BI dashboard definition'),
    displayOrder: nonNegativeInteger(raw.displayOrder, 'Invalid BI dashboard definition')
  };
}

function parseDashboardRenderer(raw: RawRecord, message: string): BiDashboardRendererSpec {
  const rendererType = enumValue(raw.rendererType, biDashboardRendererTypes, message);
  const rendererConfig = parseLooseObject(raw.rendererConfig, message);
  if (rendererType === 'GRID') {
    if (raw.rendererKey != null || Object.keys(rendererConfig).length !== 0) throw new Error(message);
    return { rendererType, rendererConfig };
  }
  return { rendererType, rendererKey: text(raw.rendererKey, message), rendererConfig };
}

function parsePublishedDashboardRenderer(value: unknown, message: string): BiDashboardRendererSpec {
  const raw = object(value, message, ['rendererType', 'rendererKey', 'rendererConfigPayload']);
  if (typeof raw.rendererConfigPayload !== 'string') throw new Error(message);
  let rendererConfig: unknown;
  try { rendererConfig = JSON.parse(raw.rendererConfigPayload); } catch { throw new Error(message); }
  return parseDashboardRenderer({ rendererType: raw.rendererType, rendererKey: raw.rendererKey, rendererConfig }, message);
}

function parseLayoutFields(raw: RawRecord, message: string) {
  return {
    gridColumns: positiveInteger(raw.gridColumns, message),
    rowHeight: positiveInteger(raw.rowHeight, message),
    gridGap: nonNegativeInteger(raw.gridGap, message)
  };
}

function parseDashboardWidget(value: unknown): BiDashboardWidget {
  const raw = object(value, 'Invalid BI dashboard definition', [
    'widgetKey',
    'chartVersionId',
    'x',
    'y',
    'w',
    'h',
    'minW',
    'minH',
    'titleOverride',
    'visible',
    'refreshSeconds'
  ]);
  return {
    widgetKey: text(raw.widgetKey, 'Invalid BI dashboard definition'),
    chartVersionId: id(raw.chartVersionId, 'Invalid BI dashboard definition'),
    x: nonNegativeInteger(raw.x, 'Invalid BI dashboard definition'),
    y: nonNegativeInteger(raw.y, 'Invalid BI dashboard definition'),
    w: positiveInteger(raw.w, 'Invalid BI dashboard definition'),
    h: positiveInteger(raw.h, 'Invalid BI dashboard definition'),
    ...(raw.minW === undefined ? {} : { minW: positiveInteger(raw.minW, 'Invalid BI dashboard definition') }),
    ...(raw.minH === undefined ? {} : { minH: positiveInteger(raw.minH, 'Invalid BI dashboard definition') }),
    ...(raw.titleOverride === undefined ? {} : { titleOverride: optionalText(raw.titleOverride, 'Invalid BI dashboard definition') }),
    ...(raw.visible === undefined ? {} : { visible: booleanValue(raw.visible, 'Invalid BI dashboard definition') }),
    ...(raw.refreshSeconds == null
      ? {}
      : { refreshSeconds: positiveInteger(raw.refreshSeconds, 'Invalid BI dashboard definition') })
  };
}

function parseDashboardFilter(value: unknown, typedDefault = false): BiDashboardFilter {
  const raw = object(value, 'Invalid BI dashboard definition', [
    'filterKey',
    'label',
    'valueType',
    'operator',
    'required',
    'defaultValue'
  ]);
  return {
    filterKey: text(raw.filterKey, 'Invalid BI dashboard definition'),
    label: text(raw.label, 'Invalid BI dashboard definition'),
    valueType: text(raw.valueType, 'Invalid BI dashboard definition'),
    operator: text(raw.operator, 'Invalid BI dashboard definition'),
    required: booleanValue(raw.required, 'Invalid BI dashboard definition'),
    ...(raw.defaultValue == null ? {} : { defaultValue: typedDefault
      ? typedScalar(raw.defaultValue, 'Invalid BI dashboard definition').value
      : scalar(raw.defaultValue, 'Invalid BI dashboard definition') })
  };
}

function parseDashboardFilterBinding(value: unknown): BiDashboardFilterBinding {
  const raw = object(value, 'Invalid BI dashboard definition', [
    'filterKey',
    'widgetKey',
    'chartVersionId',
    'dimensionVersionId',
    'queryParameterName'
  ]);
  return {
    filterKey: text(raw.filterKey, 'Invalid BI dashboard definition'),
    widgetKey: text(raw.widgetKey, 'Invalid BI dashboard definition'),
    chartVersionId: id(raw.chartVersionId, 'Invalid BI dashboard definition'),
    ...(raw.dimensionVersionId === undefined
      ? {}
      : { dimensionVersionId: optionalId(raw.dimensionVersionId, 'Invalid BI dashboard definition') }),
    ...(raw.queryParameterName === undefined
      ? {}
      : { queryParameterName: optionalText(raw.queryParameterName, 'Invalid BI dashboard definition') })
  };
}

function parseDashboardChartsByWidgetKey(value: unknown, message: string): Record<string, BiDashboardChartView> {
  const raw = object(value, message);
  return Object.fromEntries(
    Object.entries(raw).map(([widgetKey, item]) => {
      const chart = object(item, message, [
        'chartId',
        'chartVersionId',
        'chartCode',
        'chartName',
        'chartType',
        'style'
      ]);
      return [widgetKey, {
        chartId: id(chart.chartId, message),
        chartVersionId: id(chart.chartVersionId, message),
        chartCode: text(chart.chartCode, message),
        chartName: text(chart.chartName, message),
        chartType: enumValue(chart.chartType, biChartTypes, message),
        style: object(chart.style, message)
      }];
    })
  );
}

function parseDashboardQueryResult(value: unknown): BiDashboardQueryResult {
  const raw = object(value, 'Invalid BI dashboard query result', [
    'dashboardVersionId',
    'revisionNo',
    'widgets',
    'requestedAt',
    'completedAt',
    'traceId'
  ]);
  return {
    dashboardVersionId: id(raw.dashboardVersionId, 'Invalid BI dashboard query result'),
    revisionNo: positiveInteger(raw.revisionNo, 'Invalid BI dashboard query result'),
    widgets: parseArray(raw.widgets, parseWidgetResult, 'Invalid BI dashboard query result'),
    requestedAt: text(raw.requestedAt, 'Invalid BI dashboard query result'),
    completedAt: text(raw.completedAt, 'Invalid BI dashboard query result'),
    traceId: text(raw.traceId, 'Invalid BI dashboard query result')
  };
}

function parseWidgetResult(value: unknown) {
  const raw = object(value, 'Invalid BI dashboard query result', [
    'widgetKey',
    'status',
    'errorCode',
    'message',
    'data',
    'cacheHit',
    'refreshedAt'
  ]);
  const status = enumValue(raw.status, biWidgetStatuses, 'Invalid BI dashboard query result');
  const data = raw.data == null ? undefined : parseChartData(raw.data);
  if ((status === 'SUCCESS' || status === 'EMPTY') && data === undefined) {
    throw new Error('Invalid BI dashboard query result');
  }
  if ((status === 'ERROR' || status === 'WAITING_INPUT') && raw.errorCode == null) {
    throw new Error('Invalid BI dashboard query result');
  }
  return {
    widgetKey: text(raw.widgetKey, 'Invalid BI dashboard query result'),
    status,
    errorCode: optionalText(raw.errorCode, 'Invalid BI dashboard query result'),
    message: optionalText(raw.message, 'Invalid BI dashboard query result'),
    data,
    cacheHit: booleanValue(raw.cacheHit, 'Invalid BI dashboard query result'),
    refreshedAt: text(raw.refreshedAt, 'Invalid BI dashboard query result')
  };
}

function parseDatasetQueryResult(value: unknown): BiDatasetQueryResult {
  const message = 'Invalid BI dataset query result';
  const raw = object(value, message, ['columns', 'rows', 'refreshedAt']);
  const columns = parseArray(raw.columns, (column) => text(column, message), message);
  const rows = parseArray(raw.rows, (row) => {
    const rowRaw = object(row, message, ['values']);
    const values = object(rowRaw.values, message);
    if (Object.keys(values).some((key) => !columns.includes(key))) throw new Error(message);
    return { values: Object.fromEntries(Object.entries(values).map(([key, item]) => [key, typedScalar(item, message)])) };
  }, message);
  return { columns, rows, refreshedAt: text(raw.refreshedAt, message) };
}

function parseChartData(value: unknown): BiChartData {
  const message = 'Invalid BI chart data';
  const raw = object(value, message, ['columns', 'categories', 'series', 'rows', 'metrics']);
  return {
    columns: parseArray(raw.columns, parseChartColumn, message),
    categories: parseArray(raw.categories, (item) => text(item, message), message),
    series: parseArray(raw.series, parseChartSeries, message),
    rows: parseArray(raw.rows, parseChartRow, message),
    metrics: parseChartMetrics(raw.metrics)
  };
}

function parseChartColumn(value: unknown) {
  const raw = object(value, 'Invalid BI chart data', ['key', 'label', 'scalarType', 'role']);
  const scalarType = backendScalarType(raw.scalarType, 'Invalid BI chart data');
  if (scalarType === undefined) throw new Error('Invalid BI chart data');
  return { key: text(raw.key, 'Invalid BI chart data'), label: text(raw.label, 'Invalid BI chart data'),
    scalarType, role: text(raw.role, 'Invalid BI chart data') };
}

function parseChartRow(value: unknown) {
  const raw = object(value, 'Invalid BI chart data');
  return Object.fromEntries(
    Object.entries(raw).map(([key, item]) => [key, typedScalar(item, 'Invalid BI chart data').value])
  );
}

function parseChartSeries(value: unknown) {
  const raw = object(value, 'Invalid BI chart data', ['key', 'name', 'values']);
  return {
    key: text(raw.key, 'Invalid BI chart data'),
    name: text(raw.name, 'Invalid BI chart data'),
    values: parseArray(raw.values, (item) => scalar(item, 'Invalid BI chart data'), 'Invalid BI chart data')
  };
}

function parseChartMetrics(value: unknown) {
  const raw = object(value, 'Invalid BI chart data');
  return Object.fromEntries(Object.entries(raw).map(([key, item]) => [key, scalar(item, 'Invalid BI chart data')]));
}

function parseExportFileReference(value: unknown): BiExportFileReference {
  const raw = object(value, 'Invalid BI export file reference', ['fileCode', 'bizType', 'bizId']);
  return {
    fileCode: text(raw.fileCode, 'Invalid BI export file reference'),
    bizType: text(raw.bizType, 'Invalid BI export file reference'),
    bizId: text(raw.bizId, 'Invalid BI export file reference')
  };
}

function parsePngAuthorization(value: unknown): BiPngAuthorization {
  const raw = object(value, 'Invalid BI PNG authorization', ['authorizationId', 'expiresAt']);
  return {
    authorizationId: text(raw.authorizationId, 'Invalid BI PNG authorization'),
    expiresAt: text(raw.expiresAt, 'Invalid BI PNG authorization')
  };
}

function parseDashboardShareLink(value: unknown): BiDashboardShareLink {
  const raw = object(value, 'Invalid BI dashboard share link', dashboardShareLinkKeys);
  return {
    shareLinkId: id(raw.shareLinkId, 'Invalid BI dashboard share link'),
    shareToken: text(raw.shareToken, 'Invalid BI dashboard share link'),
    scenario: text(raw.scenario, 'Invalid BI dashboard share link'),
    resourceType: text(raw.resourceType, 'Invalid BI dashboard share link'),
    resourceCode: text(raw.resourceCode, 'Invalid BI dashboard share link'),
    resourceVersionId: id(raw.resourceVersionId, 'Invalid BI dashboard share link'),
    resourceRevision: positiveInteger(raw.resourceRevision, 'Invalid BI dashboard share link'),
    expiresAt: optionalText(raw.expiresAt, 'Invalid BI dashboard share link')
  };
}

function parseValidationResult(value: unknown): BiValidationResult {
  const raw = object(value, 'Invalid BI validation result', [
    'valid',
    'contentDigest',
    'issues',
    'validatedAt'
  ]);
  if (!Array.isArray(raw.issues)) {
    throw new Error('Invalid BI validation result');
  }
  return {
    valid: booleanValue(raw.valid, 'Invalid BI validation result'),
    contentDigest: text(raw.contentDigest, 'Invalid BI validation result'),
    issues: raw.issues,
    validatedAt: text(raw.validatedAt, 'Invalid BI validation result')
  };
}

function optionalValidationResult(value: unknown, message: string) {
  if (value == null) {
    return undefined;
  }
  try {
    return parseValidationResult(value);
  } catch {
    throw new Error(message);
  }
}

function parseArray<T>(value: unknown, parseItem: (item: unknown) => T, message: string): T[] {
  if (!Array.isArray(value)) {
    throw new Error(message);
  }
  return value.map((item) => parseItem(item));
}

function object(value: unknown, message: string, allowedKeys?: readonly string[]): RawRecord {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(message);
  }
  const raw = value as RawRecord;
  if (allowedKeys) {
    assertKnownKeys(raw, allowedKeys, message);
  }
  return raw;
}

function parseLooseObject(value: unknown, message: string): RawRecord {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(message);
  }
  return { ...(value as RawRecord) };
}

function assertKnownKeys(raw: RawRecord, allowedKeys: readonly string[], message: string) {
  for (const key of Object.keys(raw)) {
    if (!allowedKeys.includes(key)) {
      throw new Error(message);
    }
  }
}

function has(raw: RawRecord, key: string) {
  return Object.prototype.hasOwnProperty.call(raw, key);
}

function text(value: unknown, message: string) {
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error(message);
  }
  return value;
}

function optionalText(value: unknown, message: string) {
  if (value == null) {
    return undefined;
  }
  if (typeof value !== 'string') {
    throw new Error(message);
  }
  return value;
}





function versionNo(value: unknown, message: string) {
  return versionString(value, message);
}

function booleanValue(value: unknown, message: string) {
  if (typeof value !== 'boolean') {
    throw new Error(message);
  }
  return value;
}

function positiveInteger(value: unknown, message: string) {
  const parsed = integer(value, message);
  if (parsed < 1) {
    throw new Error(message);
  }
  return parsed;
}

function nonNegativeInteger(value: unknown, message: string) {
  const parsed = integer(value, message);
  if (parsed < 0) {
    throw new Error(message);
  }
  return parsed;
}

function integer(value: unknown, message: string) {
  if (typeof value !== 'number' || !Number.isInteger(value) || !Number.isSafeInteger(value)) {
    throw new Error(message);
  }
  return value;
}

function enumValue<T extends string>(value: unknown, candidates: readonly T[], message: string): T {
  if (typeof value !== 'string' || !candidates.includes(value as T)) {
    throw new Error(message);
  }
  return value as T;
}

function scalar(value: unknown, message: string): BiScalar {
  if (value === null || typeof value === 'string' || typeof value === 'boolean') return value;
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  throw new Error(message);
}

function typedScalar(value: unknown, message: string) {
  const raw = object(value, message, ['type', 'value']);
  const type = enumValue(raw.type, ['NULL', 'STRING', 'BOOLEAN', 'INTEGER', 'DECIMAL', 'DATE', 'INSTANT'] as const, message);
  const parsed = scalar(raw.value, message);
  if (type === 'NULL') {
    if (parsed !== null) throw new Error(message);
  } else if (type === 'BOOLEAN') {
    if (typeof parsed !== 'boolean') throw new Error(message);
  } else if (type === 'INTEGER') {
    // Long values use the API string carrier; never convert them to a JS number.
    if (typeof parsed !== 'string' || !/^-?\d+$/.test(parsed)) throw new Error(message);
  } else if (type === 'DECIMAL') {
    if (typeof parsed !== 'number' && (typeof parsed !== 'string' || !/^-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?$/.test(parsed))) throw new Error(message);
  } else if (typeof parsed !== 'string') throw new Error(message);
  return { type, value: parsed };
}

function backendScalarType(value: unknown, message: string): BiScalarType | undefined {
  if (value === 'NULL') {
    return undefined;
  }
  if (value === 'INSTANT') {
    return 'DATETIME';
  }
  return enumValue(value, biScalarTypes, message);
}
