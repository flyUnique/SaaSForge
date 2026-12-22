import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import {
  authorizeDashboardPng,
  createChart,
  createChartDraft,
  createDashboard,
  createDashboardShareLink,
  createDataset,
  createDatasetDraft,
  createDimension,
  createMetric,
  discardChartDraft,
  discardDashboardDraft,
  discardDatasetDraft,
  discardDimensionDraft,
  discardMetricDraft,
  enableDataset,
  exportDashboardCsv,
  getChart,
  getChartVersion,
  getDashboard,
  getDashboardVersion,
  getDataset,
  getDatasetVersion,
  getDimension,
  getDimensionVersion,
  getMetric,
  getMetricVersion,
  getPublishedDashboard,
  getSharedDashboard,
  listCharts,
  listDashboards,
  listDatasets,
  listDimensions,
  listMetrics,
  listPublishedDashboards,
  listPublishedQueryCatalog,
  previewChartVersion,
  previewDashboardVersion,
  previewDatasetVersion,
  previewPublishedDatasetVersion,
  publishDashboardVersion,
  publishDatasetVersion,
  queryPublishedDashboard,
  querySharedDashboard,
  updateChartDraft,
  updateChartMetadata,
  updateDashboardDraft,
  updateDashboardMetadata,
  updateDashboardNavigation,
  updateDatasetDraft,
  updateDatasetMetadata,
  updateDimensionDraft,
  updateDimensionMetadata,
  updateMetricDraft,
  updateMetricMetadata,
  validateChartVersion,
  validateDashboardVersion,
  validateDatasetVersion,
  validateDimensionVersion,
  validateMetricVersion
} from './biApi';
import type {
  BiDatasetQueryResult,
  UpdateDatasetDraftPayload
} from '../../entities/bi/catalogTypes';
import type {
  BiDashboardQueryRequest,
  UpdateDashboardDraftPayload
} from '../../entities/bi/dashboardTypes';
import type {
  UpdateChartDraftPayload,
  UpdateDimensionDraftPayload,
  UpdateMetricDraftPayload
} from '../../entities/bi/visualizationTypes';

describe('biApi', () => {
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it.each([
    ['dataset', getDatasetVersion, datasetVersionResponse],
    ['dimension', getDimensionVersion, dimensionVersionResponse],
    ['metric', getMetricVersion, metricVersionResponse],
    ['chart', getChartVersion, chartVersionResponse],
    ['dashboard', getDashboardVersion, dashboardVersionResponse]
  ] as const)('accepts native %s version audit metadata without losing exact version identity', async (_kind, read, response) => {
    const native = response({ audit: {
      createdBy: '9007199254740993', updatedByType: 'SYS_USER', updatedBy: '9007199254740993',
      publishedBy: null, createdAt: '2026-11-08 22:55:28', updatedAt: '2026-11-08 22:55:28', publishedAt: null
    } });
    mockSuccess(native);
    expect(await read(native.versionId)).toMatchObject({ versionId: native.versionId, versionNo: native.versionNo });
  });

  it('keeps ids and optimistic versions as strings', async () => {
    mockSuccess(page([datasetResponse({
      datasetId: '9007199254740993',
      versionNo: '4'
    })]));

    const result = await listDatasets({ pageNo: 1, pageSize: 20 });

    expect(result.items[0].datasetId).toBe('9007199254740993');
    expect(result.items[0].versionNo).toBe('4');
  });

  it('serializes exact list filters and lifecycle paths', async () => {
    const fetchMock = mockSuccess(page([datasetResponse()]));
    await listDatasets({
      pageNo: 2,
      pageSize: 10,
      keyword: 'sales',
      enabled: true,
      versionStatus: 'PUBLISHED'
    });
    expect(lastUrl(fetchMock)).toBe(
      '/api/v1/bi/datasets?pageNo=2&pageSize=10&keyword=sales&enabled=true&versionStatus=PUBLISHED'
    );

    fetchMock.mockResolvedValueOnce(webResponse(datasetVersionResponse()));
    await createDataset({
      code: 'SALES_DATASET',
      name: 'Sales',
      description: 'sales dataset',
      queryVersionId: '501',
      bindings: [{ name: 'region', type: 'VIEWER_FILTER', value: null }],
      maxRows: 1000,
      queryTimeoutSeconds: 30,
      cacheTtlSeconds: 60
    });
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/datasets',
      method: 'POST'
    });
    expect(lastBody(fetchMock)).toEqual({
      code: 'SALES_DATASET',
      name: 'Sales',
      description: 'sales dataset',
      queryVersionId: '501',
      bindings: [{ parameterName: 'region', bindingType: 'VIEWER_FILTER', viewerFilterKey: 'region', required: false }],
      maxRows: 1000,
      queryTimeoutSeconds: 30,
      cacheTtlSeconds: 60
    });

    fetchMock.mockResolvedValueOnce(webResponse(null));
    await enableDataset('101', '9');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/datasets/101/enable',
      method: 'POST'
    });
    expect(lastBody(fetchMock)).toEqual({ expectedVersionNo: '9' });

    fetchMock.mockResolvedValueOnce(webResponse(datasetVersionResponse({ versionId: '202' })));
    await createDatasetDraft('101');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/datasets/101/drafts',
      method: 'POST'
    });

    fetchMock.mockResolvedValueOnce(webResponse(validationResponse()));
    await discardDatasetDraft('202', '10');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dataset-versions/202?expectedVersionNo=10',
      method: 'DELETE'
    });
  });

  it.each(['create', 'update'] as const)('writes the exact native DashboardLayout record for %s', async action => {
    const fetchMock = mockSuccess(dashboardVersionResponse());
    if (action === 'create') await createDashboard(dashboardDraftPayload());
    else await updateDashboardDraft('801', dashboardDraftPayload());
    expect((lastBody(fetchMock) as { layout: unknown }).layout).toEqual({ columns: 12, rowHeight: 24, gap: 8 });
  });

  it('writes native nested Dashboard filter scalars and complete widget records without view-only keys', async () => {
    const fetchMock = mockSuccess(dashboardVersionResponse());
    await updateDashboardDraft('801', dashboardDraftPayload({
      widgets: [{ widgetKey: 'sales', chartVersionId: '601', x: 0, y: 0, w: 4, h: 3, visible: false, minW: 2, minH: 1, refreshSeconds: 19 }],
      filters: [
        { filterKey: 'minimum', label: 'Minimum', valueType: 'DECIMAL', operator: 'GTE', required: true, defaultValue: '9007199254740993.123456789' },
        { filterKey: 'seen', label: 'Seen', valueType: 'DATETIME', operator: 'GTE', required: false, defaultValue: '2026-11-08T15:00:00.123456789Z' }
      ],
      filterBindings: [{ filterKey: 'minimum', widgetKey: 'sales', chartVersionId: '601', queryParameterName: 'minimum' }]
    }));
    expect(lastBody(fetchMock)).toMatchObject({
      widgets: [{ widgetKey: 'sales', chartVersionId: '601', x: 0, y: 0, w: 4, h: 3, visible: false, minW: 2, minH: 1, refreshSeconds: 19 }],
      filters: [
        { filterKey: 'minimum', label: 'Minimum', valueType: 'DECIMAL', operator: 'GTE', required: true, defaultValue: { type: 'DECIMAL', value: '9007199254740993.123456789' } },
        { filterKey: 'seen', label: 'Seen', valueType: 'DATETIME', operator: 'GTE', required: false, defaultValue: { type: 'INSTANT', value: '2026-11-08T15:00:00.123456789Z' } }
      ]
    });
  });

  it('serializes all five draft updates to the closed native request records', async () => {
    const fetchMock = mockSuccess(datasetVersionResponse());
    await updateDatasetDraft('202', { expectedVersionNo: '10', queryVersionId: '501', bindings: [], maxRows: 10, queryTimeoutSeconds: 5, cacheTtlSeconds: 0 });
    expect(lastBody(fetchMock)).toEqual({ expectedVersionNo: '10', queryVersionId: '501', bindings: [], maxRows: 10, queryTimeoutSeconds: 5, cacheTtlSeconds: 0 });
    fetchMock.mockResolvedValueOnce(webResponse(dimensionVersionResponse()));
    await updateDimensionDraft('401', dimensionDraftPayload());
    expect(lastBody(fetchMock)).toEqual({ expectedVersionNo: '3', sourceColumn: 'region', valueType: 'STRING', semanticType: 'CATEGORY', temporalSemantics: 'ISO_V1', timeGranularities: [], allowedFilterOperators: ['EQ'] });
    fetchMock.mockResolvedValueOnce(webResponse(metricVersionResponse()));
    await updateMetricDraft('402', metricDraftPayload());
    expect(lastBody(fetchMock)).toEqual({ expectedVersionNo: '3', sourceColumn: 'revenue', aggregation: 'SUM', resultType: 'DECIMAL', emptyValuePolicy: 'ZERO' });
    fetchMock.mockResolvedValueOnce(webResponse(chartVersionResponse()));
    await updateChartDraft('601', chartDraftPayload());
    expect(lastBody(fetchMock)).toEqual({ expectedVersionNo: '7', datasetVersionId: '201', chartType: 'BAR', dimensions: [{ dimensionVersionId: '311', role: 'CATEGORY' }], metrics: [{ metricVersionId: '312', role: 'VALUE' }], style: { legend: true, tooltip: true, labels: false, colors: [] }, sort: { target: 'DIMENSION', bindingOrder: 0, direction: 'ASC', nullOrder: 'LAST' }, topN: 10 });
    fetchMock.mockResolvedValueOnce(webResponse(dashboardVersionResponse()));
    await updateDashboardDraft('801', dashboardDraftPayload());
    expect(lastBody(fetchMock)).toEqual({ expectedVersionNo: '8', title: 'Sales', subtitle: 'Monthly', description: 'Initial', viewPermissionCode: 'sales:view', layout: { columns: 12, rowHeight: 24, gap: 8 }, widgets: [], filters: [], filterBindings: [] });
  });

  it('exposes explicit resource lifecycle functions without a generic resource type API', async () => {
    const fetchMock = mockSuccess(dimensionVersionResponse());

    await createDimension(dimensionDraftPayload());
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/dimensions', method: 'POST' });

    fetchMock.mockResolvedValueOnce(webResponse(metricVersionResponse()));
    await createMetric(metricDraftPayload());
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/metrics', method: 'POST' });

    fetchMock.mockResolvedValueOnce(webResponse(chartVersionResponse()));
    await createChart(chartDraftPayload());
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/charts', method: 'POST' });
    expect(lastBody(fetchMock)).toMatchObject({
      datasetVersionId: '201',
      dimensions: [{ dimensionVersionId: '311', role: 'CATEGORY' }],
      metrics: [{ metricVersionId: '312', role: 'VALUE' }]
    });
    expect(lastBody(fetchMock)).not.toHaveProperty('datasetId');

    fetchMock.mockResolvedValueOnce(webResponse(dashboardVersionResponse()));
    await createDashboard(dashboardDraftPayload());
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/dashboards', method: 'POST' });

    fetchMock.mockResolvedValueOnce(webResponse(validationResponse()));
    await validateChartVersion('501', '7');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/chart-versions/501/validate',
      method: 'POST'
    });
    expect(lastBody(fetchMock)).toEqual({ expectedVersionNo: '7' });

    fetchMock.mockResolvedValueOnce(webResponse(dashboardVersionResponse({ versionNo: '12' })));
    await publishDashboardVersion('901', {
      expectedVersionNo: '11',
      expectedDashboardVersionNo: '4'
    });
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dashboard-versions/901/publish',
      method: 'POST'
    });
    expect(lastBody(fetchMock)).toEqual({
      expectedVersionNo: '11',
      expectedDashboardVersionNo: '4'
    });
  });

  it('treats nullable optional Chart version fields from the API as absent', async () => {
    mockSuccess(chartVersionResponse({
      dimensions: [{
        dimensionVersionId: '301',
        role: 'CATEGORY',
        orderNo: 0,
        timeGranularity: null
      }],
      metrics: [{ metricVersionId: '401', role: 'VALUE', orderNo: 0 }],
      sort: null,
      style: null,
      topN: null,
      validation: null
    }));

    const draft = await createChartDraft('501');

    expect(draft.dimensions[0]).toEqual({
      dimensionVersionId: '301',
      role: 'CATEGORY',
      orderNo: 0
    });
    expect(draft.sort).toBeUndefined();
    expect(draft.style).toBeUndefined();
    expect(draft.topN).toBeUndefined();
    expect(draft.validation).toBeUndefined();
  });

  it('serializes and parses Dashboard custom renderer metadata', async () => {
    const renderer = {
      rendererType: 'CUSTOM' as const,
      rendererKey: 'TEST_REGISTERED_RENDERER',
      rendererConfig: {
        slots: {
          overview: 'overview',
          orderFunnel: 'orderFunnel'
        },
        options: {
          subtitle: '示例指标'
        }
      }
    };
    const fetchMock = mockSuccess(dashboardVersionResponse(renderer));

    const created = await createDashboard(dashboardDraftPayload({ renderer }));

    expect(lastBody(fetchMock)).toMatchObject(renderer);
    expect(created.renderer).toEqual(renderer);

    fetchMock.mockResolvedValueOnce(webResponse(publishedDashboardResponse({ rendererSpec: { rendererType: renderer.rendererType, rendererKey: renderer.rendererKey, rendererConfigPayload: JSON.stringify(renderer.rendererConfig) } })));
    const published = await getPublishedDashboard('SALES_DASHBOARD');

    expect(published.renderer).toEqual(renderer);
  });

  it('parses published Dashboard rendererSpec returned by the backend view model', async () => {
    mockSuccess([publishedDashboardResponse({
      rendererSpec: {
        rendererType: 'CUSTOM',
        rendererKey: 'TEST_REGISTERED_RENDERER',
        rendererConfigPayload: '{"slots":{"overview":"overview"},"options":{"subtitle":"示例指标"}}'
      }
    })]);

    const dashboards = await listPublishedDashboards();

    expect(dashboards[0].renderer).toEqual({
      rendererType: 'CUSTOM',
      rendererKey: 'TEST_REGISTERED_RENDERER',
      rendererConfig: {
        slots: {
          overview: 'overview'
        },
        options: {
          subtitle: '示例指标'
        }
      }
    });
  });

  it('rejects malformed Dashboard custom renderer metadata', async () => {
    mockSuccess(publishedDashboardResponse({
      rendererType: 'CUSTOM',
      rendererConfig: { slots: { overview: 'overview' } }
    }));

    await expect(getPublishedDashboard('SALES_DASHBOARD')).rejects.toThrow('Invalid BI dashboard definition');
  });

  it('covers the remaining exact management endpoints', async () => {
    const fetchMock = mockSuccess(datasetResponse());

    await getDataset('101');
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/datasets/101');

    fetchMock.mockResolvedValueOnce(webResponse(null));
    await updateDatasetMetadata('101', {
      name: 'Sales v2',
      description: 'updated',
      expectedVersionNo: '9'
    });
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/datasets/101', method: 'PUT' });

    fetchMock.mockResolvedValueOnce(webResponse(datasetVersionResponse()));
    await getDatasetVersion('202');
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/dataset-versions/202');

    fetchMock.mockResolvedValueOnce(webResponse(datasetVersionResponse()));
    await updateDatasetDraft('202', datasetDraftPayload({ expectedVersionNo: '10' }));
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/dataset-versions/202', method: 'PUT' });

    fetchMock.mockResolvedValueOnce(webResponse(validationResponse()));
    await validateDatasetVersion('202', '10');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dataset-versions/202/validate',
      method: 'POST'
    });

    fetchMock.mockResolvedValueOnce(webResponse(datasetQueryResultResponse()));
    await previewDatasetVersion('202', { viewerFilterValues: { region: { type: 'STRING', value: 'HK' } } });
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dataset-versions/202/preview',
      method: 'POST'
    });

    fetchMock.mockResolvedValueOnce(webResponse(backendDatasetQueryResultResponse()));
    const preview = await previewDatasetVersion('202', { viewerFilterValues: {} });
    expect(preview).toEqual(backendDatasetQueryResultResponse());

    fetchMock.mockResolvedValueOnce(webResponse(backendDatasetQueryResultResponse()));
    const publishedPreview = await previewPublishedDatasetVersion('9007199254740993', { viewerFilterValues: {} });
    expect(lastCall(fetchMock)).toEqual({ url: '/api/v1/bi/published-dataset-versions/9007199254740993/preview', method: 'POST' });
    expect(publishedPreview).toEqual(backendDatasetQueryResultResponse());

    fetchMock.mockResolvedValueOnce(webResponse(datasetVersionResponse()));
    await publishDatasetVersion('202', {
      expectedVersionNo: '10',
      expectedDatasetVersionNo: '8'
    });
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dataset-versions/202/publish',
      method: 'POST'
    });

    fetchMock.mockResolvedValueOnce(webResponse(page([dimensionResponse()])));
    await listDimensions({ pageNo: 1, pageSize: 20, datasetId: '101' });
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/dimensions?pageNo=1&pageSize=20&datasetId=101');

    fetchMock.mockResolvedValueOnce(webResponse(dimensionResponse()));
    await getDimension('301');
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/dimensions/301');

    fetchMock.mockResolvedValueOnce(webResponse(null));
    await updateDimensionMetadata('301', metadataPayload());
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/dimensions/301', method: 'PUT' });

    fetchMock.mockResolvedValueOnce(webResponse(dimensionVersionResponse()));
    const dimensionVersion = await getDimensionVersion('401');
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/dimension-versions/401');
    expect(dimensionVersion.filterOperators).toEqual(['EQ', 'IN', 'IS_NULL']);

    fetchMock.mockResolvedValueOnce(webResponse(dimensionVersionResponse()));
    await updateDimensionDraft('401', dimensionDraftPayload({ expectedVersionNo: '3' }));
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/dimension-versions/401', method: 'PUT' });

    fetchMock.mockResolvedValueOnce(webResponse(validationResponse()));
    await validateDimensionVersion('401', '3');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dimension-versions/401/validate',
      method: 'POST'
    });

    fetchMock.mockResolvedValueOnce(webResponse(dimensionVersionResponse()));
    await discardDimensionDraft('401', '3');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dimension-versions/401?expectedVersionNo=3',
      method: 'DELETE'
    });

    fetchMock.mockResolvedValueOnce(webResponse(page([metricResponse()])));
    await listMetrics({ pageNo: 1, pageSize: 20, keyword: 'revenue' });
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/metrics?pageNo=1&pageSize=20&keyword=revenue');

    fetchMock.mockResolvedValueOnce(webResponse(metricResponse()));
    await getMetric('302');
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/metrics/302');

    fetchMock.mockResolvedValueOnce(webResponse(null));
    await updateMetricMetadata('302', metadataPayload());
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/metrics/302', method: 'PUT' });

    fetchMock.mockResolvedValueOnce(webResponse(metricVersionResponse()));
    await getMetricVersion('402');
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/metric-versions/402');

    fetchMock.mockResolvedValueOnce(webResponse(metricVersionResponse()));
    await updateMetricDraft('402', metricDraftPayload({ expectedVersionNo: '3' }));
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/metric-versions/402', method: 'PUT' });

    fetchMock.mockResolvedValueOnce(webResponse(validationResponse()));
    await validateMetricVersion('402', '3');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/metric-versions/402/validate',
      method: 'POST'
    });

    fetchMock.mockResolvedValueOnce(webResponse(metricVersionResponse()));
    await discardMetricDraft('402', '3');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/metric-versions/402?expectedVersionNo=3',
      method: 'DELETE'
    });

    fetchMock.mockResolvedValueOnce(webResponse(page([chartResponse()])));
    await listCharts({ pageNo: 1, pageSize: 20, enabled: false });
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/charts?pageNo=1&pageSize=20&enabled=false');

    fetchMock.mockResolvedValueOnce(webResponse(chartResponse()));
    await getChart('501');
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/charts/501');

    fetchMock.mockResolvedValueOnce(webResponse(null));
    await updateChartMetadata('501', metadataPayload());
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/charts/501', method: 'PUT' });

    fetchMock.mockResolvedValueOnce(webResponse(chartVersionResponse()));
    await getChartVersion('601');
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/chart-versions/601');

    fetchMock.mockResolvedValueOnce(webResponse(chartVersionResponse()));
    await updateChartDraft('601', chartDraftPayload({ expectedVersionNo: '7' }));
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/chart-versions/601', method: 'PUT' });
    expect(lastBody(fetchMock)).toMatchObject({
      expectedVersionNo: '7',
      datasetVersionId: '201',
      dimensions: [{ dimensionVersionId: '311', role: 'CATEGORY' }],
      metrics: [{ metricVersionId: '312', role: 'VALUE' }]
    });
    expect(lastBody(fetchMock)).not.toHaveProperty('datasetId');

    fetchMock.mockResolvedValueOnce(webResponse({ columns: [], categories: [], series: [], metrics: {}, rows: [] }));
    await previewChartVersion('601', {
      expectedVersionNo: '7',
      filters: [],
      result: preview
    });
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/chart-versions/601/preview',
      method: 'POST'
    });
    expect(lastBody(fetchMock)).toMatchObject({
      result: {
        columns: ['stage_name', 'stage_value', 'seen_at', 'empty_value'],
        refreshedAt: '2026-08-20T05:00:01Z',
        rows: [
          {
            values: {
              stage_name: { type: 'STRING', value: '访问商品' },
              stage_value: { type: 'INTEGER', value: '128' },
              seen_at: { type: 'INSTANT', value: '2026-08-20T05:00:00Z' },
              empty_value: { type: 'NULL', value: null }
            }
          }
        ]
      }
    });

    fetchMock.mockResolvedValueOnce(webResponse({ columns: [], categories: [], series: [], metrics: {}, rows: [] }));
    await previewChartVersion('601', {
      expectedVersionNo: '7',
      filters: [],
      result: { columns: preview.columns, rows: [], refreshedAt: '2026-08-20T05:00:01Z' }
    });
    expect(lastBody(fetchMock)).toMatchObject({
      result: {
        columns: ['stage_name', 'stage_value', 'seen_at', 'empty_value'],
        refreshedAt: '2026-08-20T05:00:01Z',
        rows: []
      }
    });

    fetchMock.mockResolvedValueOnce(webResponse(chartVersionResponse()));
    await discardChartDraft('601', '7');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/chart-versions/601?expectedVersionNo=7',
      method: 'DELETE'
    });

    fetchMock.mockResolvedValueOnce(webResponse(page([dashboardResponse()])));
    await listDashboards({ pageNo: 1, pageSize: 20, versionStatus: 'DRAFT' });
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/dashboards?pageNo=1&pageSize=20&versionStatus=DRAFT');

    fetchMock.mockResolvedValueOnce(webResponse(dashboardResponse()));
    await getDashboard('701');
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/dashboards/701');

    fetchMock.mockResolvedValueOnce(webResponse(null));
    await updateDashboardMetadata('701', metadataPayload());
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/dashboards/701', method: 'PUT' });

    fetchMock.mockResolvedValueOnce(webResponse(null));
    await updateDashboardNavigation('701', {
      isDefault: true,
      displayOrder: 5,
      expectedVersionNo: '8'
    });
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dashboards/701/navigation',
      method: 'PUT'
    });

    fetchMock.mockResolvedValueOnce(webResponse(dashboardVersionResponse()));
    await getDashboardVersion('801');
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/dashboard-versions/801');

    fetchMock.mockResolvedValueOnce(webResponse(dashboardVersionResponse()));
    await updateDashboardDraft('801', dashboardDraftPayload({ expectedVersionNo: '8' }));
    expect(lastCall(fetchMock)).toMatchObject({ url: '/api/v1/bi/dashboard-versions/801', method: 'PUT' });

    fetchMock.mockResolvedValueOnce(webResponse(validationResponse()));
    await validateDashboardVersion('801', '8');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dashboard-versions/801/validate',
      method: 'POST'
    });

    fetchMock.mockResolvedValueOnce(webResponse({
      definition: dashboardVersionResponse({
        validation: {
          valid: true,
          contentDigest: 'digest',
          issues: [],
          validatedAt: '2026-08-20 16:22:40'
        },
        widgets: [{
          widgetKey: 'overview',
          chartVersionId: '601',
          x: 0,
          y: 0,
          w: 12,
          h: 6,
          minW: 6,
          minH: 4,
          titleOverride: '总览',
          visible: true,
          refreshSeconds: 60
        }]
      }),
      validation: {
        valid: true,
        contentDigest: 'digest',
        issues: [],
        validatedAt: '2026-08-20 16:22:40'
      }
    }));
    const dashboardPreview = await previewDashboardVersion('801', '8');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dashboard-versions/801/preview',
      method: 'POST'
    });
    expect(dashboardPreview.definition.widgets[0]).toMatchObject({
      widgetKey: 'overview',
      titleOverride: '总览'
    });
    expect(dashboardPreview.validation.contentDigest).toBe('digest');

    fetchMock.mockResolvedValueOnce(webResponse(dashboardVersionResponse()));
    await discardDashboardDraft('801', '8');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dashboard-versions/801?expectedVersionNo=8',
      method: 'DELETE'
    });
  });

  it('parses editable Chart and Dashboard version details from management endpoints', async () => {
    const backendValidation = {
      valid: true,
      contentDigest: 'digest',
      issues: [],
      validatedAt: '2026-08-18T08:00:00Z'
    };
    const fetchMock = mockSuccess(chartVersionResponse({
      dimensions: [{
        dimensionVersionId: '401',
        role: 'CATEGORY',
        orderNo: 0,
        timeGranularity: 'DAY'
      }],
      metrics: [{
        metricVersionId: '402',
        role: 'VALUE',
        orderNo: 0
      }],
      sort: {
        target: 'DIMENSION',
        bindingOrder: 0,
        direction: 'DESC',
        nullOrder: 'LAST'
      },
      style: {
        legend: true,
        presentation: 'metric-card-grid',
        columns: 3
      },
      topN: 5,
      validation: backendValidation
    }));

    const chart = await getChartVersion('601');

    expect(chart).toMatchObject({
      dimensions: [{ dimensionVersionId: '401', role: 'CATEGORY', orderNo: 0, timeGranularity: 'DAY' }],
      metrics: [{ metricVersionId: '402', role: 'VALUE', orderNo: 0 }],
      sort: { target: 'DIMENSION', bindingOrder: 0, direction: 'DESC', nullOrder: 'LAST' },
      style: { legend: true, presentation: 'metric-card-grid', columns: 3 },
      topN: 5,
      validation: { contentDigest: 'digest' }
    });

    fetchMock.mockResolvedValueOnce(webResponse(dashboardVersionResponse({
      widgets: [{
        widgetKey: 'overview',
        chartVersionId: '601',
        x: 0,
        y: 0,
        w: 6,
        h: 4,
        minW: 3,
        minH: 2,
        titleOverride: '经营总览',
        visible: true,
        refreshSeconds: 60
      }],
      filters: [{
        filterKey: 'region',
        label: '区域',
        valueType: 'STRING',
        operator: 'EQ',
        required: false,
        defaultValue: 'HK'
      }],
      filterBindings: [{
        filterKey: 'region',
        widgetKey: 'overview',
        chartVersionId: '601',
        dimensionVersionId: '401'
      }],
      validation: backendValidation
    })));

    const dashboard = await getDashboardVersion('801');

    expect(dashboard).toMatchObject({
      widgets: [{ widgetKey: 'overview', chartVersionId: '601', titleOverride: '经营总览' }],
      filters: [{ filterKey: 'region', defaultValue: 'HK' }],
      filterBindings: [{ filterKey: 'region', widgetKey: 'overview', dimensionVersionId: '401' }],
      validation: { contentDigest: 'digest' }
    });
  });

  it('parses catalog, dashboard query, csv export and png authorization contracts', async () => {
    const fetchMock = mockSuccess([
      {
        queryId: '201',
        queryCode: 'test_bi_query',
        queryVersionId: '301',
        queryVersionDigest: 'digest',
        dataSourceId: '401',
        dataSourceVersionId: '501',
        dataScopeResourceCode: 'ORDER_FACT',
        dataScopeEnforcement: 'SQL_GUARD',
        parameterSchemaSnapshot: '{"type":"object","properties":{}}',
        outputSchemaSnapshot: '[{"name":"amount","type":"DECIMAL","sensitive":false}]',
        maxRows: 1000,
        queryTimeoutSeconds: 30
      }
    ]);

    const catalog = await listPublishedQueryCatalog();
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/published-query-catalog');
    expect(catalog[0].queryCode).toBe('test_bi_query');
    expect(catalog[0].parameterSchemaSnapshot).toBe('{"type":"object","properties":{}}');
    expect(catalog[0].outputSchemaSnapshot).toContain('"amount"');

    fetchMock.mockResolvedValueOnce(webResponse([publishedDashboardResponse()]));
    const dashboards = await listPublishedDashboards();
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/dashboards/published');
    expect(dashboards[0].dashboardId).toBe('701');
    expect(dashboards[0].layout).toEqual({ gridColumns: 12, rowHeight: 24, gridGap: 8 });
    expect(dashboards[0].chartsByWidgetKey.kpi.chartType).toBe('KPI');

    fetchMock.mockResolvedValueOnce(webResponse(publishedDashboardResponse()));
    await getPublishedDashboard('SALES_DASHBOARD');
    expect(lastUrl(fetchMock)).toBe('/api/v1/bi/dashboards/SALES_DASHBOARD/published');

    fetchMock.mockResolvedValueOnce(webResponse(dashboardQueryResultResponse()));
    const result = await queryPublishedDashboard('SALES_DASHBOARD', {
      filters: {
        region: { value: 'HK' }
      },
      widgetKeys: ['kpi'],
      forceRefresh: true
    });
    expect(result.widgets[0].status).toBe('SUCCESS');
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dashboards/SALES_DASHBOARD/query',
      method: 'POST'
    });

    fetchMock.mockResolvedValueOnce(webResponse(dashboardQueryResultResponse({
                  requestedAt: '2026-08-19 14:33:55',
      completedAt: '2026-08-19 14:33:56',
      widgets: [widgetResponse({
                        cacheHit: false,
        refreshedAt: '2026-08-19 14:33:56',
        data: {
          columns: [
            { key: 'DIM_DAILY_METRIC_NAME', label: '指标名称', scalarType: 'STRING', role: 'TABLE_COLUMN' },
            { key: 'MTR_DAILY_METRIC_VALUE', label: '指标值', scalarType: 'DECIMAL', role: 'TABLE_COLUMN' },
            { key: 'REFRESHED_AT', label: '刷新时间', scalarType: 'INSTANT', role: 'TABLE_COLUMN' }
          ],
          rows: [
            {
              DIM_DAILY_METRIC_NAME: { type: 'STRING', value: '注册客户数（今日）' },
              MTR_DAILY_METRIC_VALUE: { type: 'DECIMAL', value: 0 },
              REFRESHED_AT: { type: 'INSTANT', value: '2026-08-20T05:00:00Z' }
            }
          ],
          categories: [],
          series: [],
          metrics: {}
        }
      })]
    })));
    const backendResult = await queryPublishedDashboard('DASH_DAILY_REPORT', {
      expectedRevision: 1,
      filters: {},
      widgetKeys: [],
      forceRefresh: true
    });
    expect(backendResult.requestedAt).toBe('2026-08-19 14:33:55');
    expect(backendResult.completedAt).toBe('2026-08-19 14:33:56');
    expect(backendResult.widgets[0].refreshedAt).toBe('2026-08-19 14:33:56');
    expect(backendResult.widgets[0].cacheHit).toBe(false);
    expect(backendResult.widgets[0].data?.rows?.[0]).toEqual({
      DIM_DAILY_METRIC_NAME: '注册客户数（今日）',
      MTR_DAILY_METRIC_VALUE: 0,
      REFRESHED_AT: '2026-08-20T05:00:00Z'
    });

    fetchMock.mockResolvedValueOnce(webResponse({
      fileCode: 'file_csv_1',
      bizType: 'BI_DASHBOARD_EXPORT',
      bizId: 'encoded-ref'
    }));
    const file = await exportDashboardCsv('SALES_DASHBOARD', {
      expectedRevision: 3,
      filters: {},
      widgetKeys: ['table']
    });
    expect(file).toEqual({
      fileCode: 'file_csv_1',
      bizType: 'BI_DASHBOARD_EXPORT',
      bizId: 'encoded-ref'
    });

    fetchMock.mockResolvedValueOnce(webResponse({
      authorizationId: 'png-auth',
      expiresAt: '2026-08-18 16:05:00'
    }));
    const authorization = await authorizeDashboardPng('SALES_DASHBOARD', 3);
    expect(lastBody(fetchMock)).toEqual({ expectedRevision: 3 });
    expect(authorization.expiresAt).toBe('2026-08-18 16:05:00');

    fetchMock.mockResolvedValueOnce(webResponse({
      shareLinkId: '901',
      shareToken: 'public-token',
      scenario: 'BI_DASHBOARD_VIEW',
      resourceType: 'BI_DASHBOARD',
      resourceCode: 'SALES_DASHBOARD',
      resourceVersionId: '801',
      resourceRevision: 3,
      versionNo: '0',
      extensionPayload: { authoritySchemaVersion: 1 },
      expiresAt: '2026-08-27 18:00:00'
    }));
    const shareLink = await createDashboardShareLink('SALES_DASHBOARD', { expectedRevision: 3 });
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/bi/dashboards/SALES_DASHBOARD/share-links',
      method: 'POST'
    });
    expect(lastBody(fetchMock)).toEqual({ expectedRevision: 3 });
    expect(shareLink.shareLinkId).toBe('901');
    expect(shareLink.shareToken).toBe('public-token');
    expect(shareLink.resourceType).toBe('BI_DASHBOARD');

    fetchMock.mockResolvedValueOnce(webResponse(publishedDashboardResponse()));
    await getSharedDashboard('public-token');
    expect(lastUrl(fetchMock)).toBe('/api/v1/public/share-links/public-token/bi-dashboard');

    fetchMock.mockResolvedValueOnce(webResponse(dashboardQueryResultResponse()));
    await querySharedDashboard('public-token', {
      expectedRevision: 3,
      filters: { region: { value: 'HK' } },
      forceRefresh: true
    });
    expect(lastCall(fetchMock)).toMatchObject({
      url: '/api/v1/public/share-links/public-token/bi-dashboard/query',
      method: 'POST'
    });
    expect(lastBody(fetchMock)).toEqual({
      filters: { region: { value: 'HK' } },
      forceRefresh: true
    });
  });

  it('sends the native public query refresh default explicitly', async () => {
    const fetchMock = mockSuccess(dashboardQueryResultResponse());
    await querySharedDashboard('public-token', { filters: {} });
    expect(lastBody(fetchMock)).toEqual({ filters: {}, forceRefresh: false });
  });

  it('never serializes trusted context overrides', async () => {
    const fetchMock = mockSuccess(dashboardQueryResultResponse());

    await queryPublishedDashboard('TEST_DASHBOARD', {
      filters: {},
      widgetKeys: ['w1'],
      forceRefresh: true,
      tenantId: '9',
      appId: '1',
      userId: '1001'
    } as BiDashboardQueryRequest & Record<string, unknown>);

    expect(lastBody(fetchMock)).toEqual({ filters: {}, widgetKeys: ['w1'], forceRefresh: true });
    expect(lastBody(fetchMock)).not.toHaveProperty('tenantId');
    expect(lastBody(fetchMock)).not.toHaveProperty('appId');
    expect(lastBody(fetchMock)).not.toHaveProperty('userId');
  });

  it('rejects malformed enum, schema and scalar response boundaries', async () => {
    mockSuccess(page([datasetResponse({ enabled: 'yes' })]));
    await expect(listDatasets({ pageNo: 1, pageSize: 20 })).rejects.toThrow('Invalid BI dataset');

    mockSuccess(page([chartResponse({ chartType: 'FUNNEL' })]));
    await expect(listCharts({ pageNo: 1, pageSize: 20 })).rejects.toThrow('Invalid BI chart');

    mockSuccess([
      {
        queryId: '201',
        queryCode: 'test_bi_query',
        queryVersionId: '301',
        queryVersionDigest: 'digest',
        dataSourceId: '401',
        dataSourceVersionId: '501',
        dataScopeResourceCode: 'ORDER_FACT',
        dataScopeEnforcement: 'UNKNOWN',
        maxRows: 1000,
        queryTimeoutSeconds: 30
      }
    ]);
    await expect(listPublishedQueryCatalog()).rejects.toThrow('Invalid BI published query');

    mockSuccess(datasetQueryResultResponse({ rows: [{ region: ['HK'] }] }));
    await expect(previewDatasetVersion('202', { viewerFilterValues: {} }))
      .rejects.toThrow('Invalid BI dataset query result');

    mockSuccess(dashboardQueryResultResponse({ widgets: [{ ...widgetResponse(), status: 'LOADING' }] }));
    await expect(queryPublishedDashboard('TEST_DASHBOARD', { filters: {} }))
      .rejects.toThrow('Invalid BI dashboard query result');

    mockSuccess(dashboardQueryResultResponse({ widgets: [{ ...widgetResponse(), data: { rows: [{}] } }] }));
    await expect(queryPublishedDashboard('TEST_DASHBOARD', { filters: {} }))
      .rejects.toThrow('Invalid BI chart data');
  });
});

function mockSuccess(data: unknown) {
  const fetchMock = vi.fn().mockResolvedValue(webResponse(data));
  vi.stubGlobal('fetch', fetchMock);
  setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  return fetchMock;
}

function webResponse(data: unknown) {
  return {
    ok: true,
    status: 200,
    json: async () => ({ success: true, data })
  };
}

function lastCall(fetchMock: ReturnType<typeof vi.fn>) {
  const [url, init] = fetchMock.mock.calls.at(-1) ?? [];
  return {
    url,
    method: (init as RequestInit | undefined)?.method ?? 'GET'
  };
}

function lastUrl(fetchMock: ReturnType<typeof vi.fn>) {
  return lastCall(fetchMock).url;
}

function lastBody(fetchMock: ReturnType<typeof vi.fn>) {
  const [, init] = fetchMock.mock.calls.at(-1) ?? [];
  return JSON.parse(((init as RequestInit | undefined)?.body as string | undefined) ?? '{}') as unknown;
}

function page(items: unknown[]) {
  return {
    items,
    total: String(items.length),
    pageNo: 1,
    pageSize: 20,
    totalPages: "1",
    hasNext: false
  };
}

function datasetResponse(overrides: Record<string, unknown> = {}) {
  return {
    datasetId: '101',
    code: 'SALES_DATASET',
    name: 'Sales',
    description: 'sales dataset',
    currentPublishedVersionId: '202',
    enabled: true,
    createdBy: '1001',
    updatedBy: '1001',
    versionNo: '8',
    ...overrides
  };
}

function datasetVersionResponse(overrides: Record<string, unknown> = {}) {
  return {
    versionId: '202',
    datasetId: '101',
    revisionNo: 3,
    status: 'DRAFT',
    queryVersionId: '501',
    maxRows: 1000,
    queryTimeoutSeconds: 30,
    cacheTtlSeconds: 60,
    versionNo: '10',
    ...overrides
  };
}

function dimensionResponse(overrides: Record<string, unknown> = {}) {
  return {
    dimensionId: '301',
    datasetId: '101',
    code: 'REGION',
    name: 'Region',
    description: 'Region',
    currentPublishedVersionId: '401',
    enabled: true,
    versionNo: '3',
    ...overrides
  };
}

function dimensionVersionResponse(overrides: Record<string, unknown> = {}) {
  return {
    versionId: '401',
    dimensionId: '301',
    datasetId: '101',
    datasetVersionId: '202',
    revisionNo: 2,
    status: 'DRAFT',
    sourceColumn: 'region',
    valueType: 'STRING',
    semanticType: 'CATEGORY',
    temporalSemantics: 'ISO_V1',
    timeGranularities: [],
    filterOperators: ['EQ', 'IN', 'IS_NULL'],
    analysisTimeZone: null,
    versionNo: '3',
    ...overrides
  };
}

function metricResponse(overrides: Record<string, unknown> = {}) {
  return {
    metricId: '302',
    datasetId: '101',
    code: 'REVENUE',
    name: 'Revenue',
    description: 'Revenue',
    currentPublishedVersionId: '402',
    enabled: true,
    versionNo: '3',
    ...overrides
  };
}

function metricVersionResponse(overrides: Record<string, unknown> = {}) {
  return {
    versionId: '402',
    metricId: '302',
    datasetId: '101',
    datasetVersionId: '202',
    revisionNo: 2,
    status: 'DRAFT',
    sourceColumn: 'revenue',
    aggregation: 'SUM',
    resultType: 'DECIMAL',
    versionNo: '3',
    ...overrides
  };
}

function chartResponse(overrides: Record<string, unknown> = {}) {
  return {
    chartId: '501',
    code: 'SALES_BAR',
    name: 'Sales Bar',
    description: 'Sales',
    currentPublishedVersionId: '601',
    enabled: true,
    versionNo: '7',
    ...overrides
  };
}

function chartVersionResponse(overrides: Record<string, unknown> = {}) {
  return {
    versionId: '601',
    chartId: '501',
    datasetVersionId: '202',
    revisionNo: 2,
    status: 'DRAFT',
    chartType: 'BAR',
    versionNo: '7',
    ...overrides
  };
}

function dashboardResponse(overrides: Record<string, unknown> = {}) {
  return {
    dashboardId: '701',
    code: 'SALES_DASHBOARD',
    name: 'Sales',
    description: 'Sales dashboard',
    currentPublishedVersionId: '801',
    enabled: true,
    isDefault: false,
    displayOrder: 10,
    versionNo: '8',
    ...overrides
  };
}

function dashboardVersionResponse(overrides: Record<string, unknown> = {}) {
  return {
    versionId: '801',
    dashboardId: '701',
    revisionNo: 3,
    status: 'DRAFT',
    title: 'Sales',
    subtitle: 'Monthly',
    description: 'Sales dashboard',
    viewPermissionCode: 'sales:view',
    gridColumns: 12,
    rowHeight: 24,
    gridGap: 8,
    rendererType: 'GRID',
    rendererConfig: {},
    versionNo: '8',
    ...overrides
  };
}

function publishedDashboardResponse(overrides: Record<string, unknown> = {}) {
  return {
    dashboardId: '701',
    dashboardCode: 'SALES_DASHBOARD',
    dashboardName: 'Sales',
    dashboardVersionId: '801',
    revisionNo: 3,
    title: 'Sales',
    gridColumns: 12,
    rowHeight: 24,
    gridGap: 8,
    rendererSpec: { rendererType: 'GRID', rendererConfigPayload: '{}' },
    widgets: [{
      widgetKey: 'kpi',
      chartVersionId: '601',
      x: 0,
      y: 0,
      w: 6,
      h: 4,
      minW: 3,
      minH: 2,
      titleOverride: 'Revenue',
      visible: true
    }],
    filters: [],
    filterBindings: [],
    chartsByWidgetKey: {
      kpi: {
        chartId: '501',
        chartVersionId: '601',
        chartCode: 'REVENUE_KPI',
        chartName: 'Revenue KPI',
        chartType: 'KPI',
        style: {}
      }
    },
    isDefault: false,
    displayOrder: 10,
    ...overrides
  };
}

function validationResponse() {
  return {
    valid: true,
    contentDigest: 'digest',
    issues: [],
    validatedAt: '2026-08-18 16:00:00'
  };
}

function datasetQueryResultResponse(overrides: Record<string, unknown> = {}): BiDatasetQueryResult {
  return { columns: ['region', 'revenue'], rows: [{ values: { region: { type: 'STRING', value: 'HK' },
    revenue: { type: 'DECIMAL', value: 12.30 } } }], refreshedAt: '2026-08-20T05:00:01Z', ...overrides };
}

function backendDatasetQueryResultResponse(overrides: Record<string, unknown> = {}) {
  return {
    columns: ['stage_name', 'stage_value', 'seen_at', 'empty_value'],
    rows: [
      {
        values: {
          stage_name: { type: 'STRING', value: '访问商品' },
          stage_value: { type: 'INTEGER', value: '128' },
          seen_at: { type: 'INSTANT', value: '2026-08-20T05:00:00Z' },
          empty_value: { type: 'NULL', value: null }
        }
      }
    ],
    refreshedAt: '2026-08-20T05:00:01Z',
    ...overrides
  };
}

function dashboardQueryResultResponse(overrides: Record<string, unknown> = {}) {
  return {
    dashboardVersionId: '801',
    revisionNo: 3,
    widgets: [widgetResponse()],
    requestedAt: '2026-08-18 16:00:00',
    completedAt: '2026-08-18 16:05:00',
    traceId: 'trace-bi',
    ...overrides
  };
}

function widgetResponse(overrides: Record<string, unknown> = {}) {
  return {
    widgetKey: 'kpi',
    status: 'SUCCESS',
    data: {
      columns: [], categories: [], series: [], rows: [], metrics: { revenue: 12.30 }
    },
    cacheHit: false,
    refreshedAt: '2026-08-18 16:00:00',
    ...overrides
  };
}

function datasetDraftPayload(overrides: Partial<UpdateDatasetDraftPayload> = {}): UpdateDatasetDraftPayload {
  return {
    expectedVersionNo: '10',
    queryVersionId: '501',
    bindings: [{ name: 'region', type: 'VIEWER_FILTER', value: null }],
    maxRows: 1000,
    queryTimeoutSeconds: 30,
    cacheTtlSeconds: 60,
    ...overrides
  };
}

function dimensionDraftPayload(overrides: Partial<UpdateDimensionDraftPayload> = {}): UpdateDimensionDraftPayload {
  return {
    code: 'REGION',
    name: 'Region',
    description: 'Region',
    datasetId: '101',
    sourceColumn: 'region',
    valueType: 'STRING',
    semanticType: 'CATEGORY',
    expectedVersionNo: '3',
    temporalSemantics: 'ISO_V1',
    timeGranularities: [],
    filterOperators: ['EQ'],
    analysisTimeZone: undefined,
    ...overrides
  };
}

function metricDraftPayload(overrides: Partial<UpdateMetricDraftPayload> = {}): UpdateMetricDraftPayload {
  return {
    code: 'REVENUE',
    name: 'Revenue',
    description: 'Revenue',
    datasetId: '101',
    sourceColumn: 'revenue',
    aggregation: 'SUM',
    resultType: 'DECIMAL',
    expectedVersionNo: '3',
    emptyValuePolicy: 'ZERO',
    ...overrides
  };
}

function chartDraftPayload(overrides: Partial<UpdateChartDraftPayload> = {}): UpdateChartDraftPayload {
  return {
    code: 'SALES_BAR',
    name: 'Sales Bar',
    description: 'Sales',
    datasetVersionId: '201',
    chartType: 'BAR',
    dimensions: [{ dimensionVersionId: '311', role: 'CATEGORY' }],
    metrics: [{ metricVersionId: '312', role: 'VALUE' }],
    style: { legend: true, tooltip: true, labels: false, colors: [] },
    sort: { target: 'DIMENSION', bindingOrder: 0, direction: 'ASC', nullOrder: 'LAST' },
    expectedVersionNo: '7',
    topN: 10,
    ...overrides
  };
}

function dashboardDraftPayload(overrides: Partial<UpdateDashboardDraftPayload> = {}): UpdateDashboardDraftPayload {
  return {
    code: 'SALES_DASHBOARD',
    name: 'Sales',
    description: 'Sales dashboard',
    expectedVersionNo: '8',
    title: 'Sales',
    subtitle: 'Monthly',
    versionDescription: 'Initial',
    viewPermissionCode: 'sales:view',
    layout: { gridColumns: 12, rowHeight: 24, gridGap: 8 },
    widgets: [],
    filters: [],
    filterBindings: [],
    ...overrides
  };
}

function metadataPayload() {
  return {
    name: 'Updated',
    description: 'updated',
    expectedVersionNo: '3'
  };
}
