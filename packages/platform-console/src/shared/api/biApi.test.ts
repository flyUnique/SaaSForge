import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession } from './authSessionStorage';
import {
  createDataset,
  getDataset,
  getDatasetVersion,
  getDashboardVersion,
  previewDatasetVersion,
  previewChartVersion,
  queryPublishedDashboard,
  getPublishedDashboard,
  validateDatasetVersion,
  updateDatasetDraft
} from './biApi';

describe('platform biApi', () => {
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('reads withdrawn native history without turning it into an executable version', async () => {
    mockSuccess({ ...datasetVersionResponse(), status: 'WITHDRAWN' });
    expect((await getDatasetVersion('202')).status).toBe('WITHDRAWN');
  });

  it('preserves current query timing and cache facts', async () => {
    mockSuccess({ dashboardVersionId: '202', revisionNo: 1, widgets: [{
      widgetKey: 'sales', status: 'SUCCESS', cacheHit: true, refreshedAt: '2026-10-01T00:00:00Z',
      data: { columns: [], categories: [], series: [], rows: [], metrics: { sales: 10 } }
    }], requestedAt: '2026-10-01T00:00:00Z', completedAt: '2026-10-01T00:00:01Z', traceId: 'trace' });
    expect(await queryPublishedDashboard('sales', { filters: {} })).toMatchObject({
      requestedAt: '2026-10-01T00:00:00Z', completedAt: '2026-10-01T00:00:01Z',
      widgets: [{ cacheHit: true, refreshedAt: '2026-10-01T00:00:00Z' }]
    });
  });

  it.each([
    { generatedAt: 'old', expiresAt: 'old' },
    { requestedAt: 'now', completedAt: 'now', widgets: [{ widgetKey: 'sales', status: 'SUCCESS', cacheHit: false, generatedAt: 'old', data: { metrics: [] } }] }
  ])('rejects obsolete query fields %j', async (overrides) => {
    mockSuccess({ dashboardVersionId: '202', revisionNo: 1, widgets: [], traceId: 'trace', ...overrides });
    await expect(queryPublishedDashboard('sales', { filters: {} })).rejects.toThrow();
  });

  it('rejects the old dataset column and untyped row shape', async () => {
    mockSuccess({ columns: [{ name: 'total', type: 'INTEGER', sensitive: false }], rows: [{ total: 1 }] });
    await expect(previewDatasetVersion('202', { viewerFilterValues: {} })).rejects.toThrow();
  });

  it('keeps typed INTEGER values lossless and rejects unsafe numeric carriers', async () => {
    mockSuccess({ columns: ['id'], rows: [{ values: { id: { type: 'INTEGER', value: '9007199254740993' } } }], refreshedAt: '2026-10-01T00:00:00Z' });
    expect((await previewDatasetVersion('202', { viewerFilterValues: {} })).rows[0].values.id.value).toBe('9007199254740993');
    mockSuccess({ columns: ['id'], rows: [{ values: { id: { type: 'INTEGER', value: 9007199254740992 } } }], refreshedAt: '2026-10-01T00:00:00Z' });
    await expect(previewDatasetVersion('202', { viewerFilterValues: {} })).rejects.toThrow();
  });

  it('accepts finite DECIMAL dataset values beyond the safe integer range', async () => {
    mockSuccess({ columns: ['amount'], rows: [{ values: { amount: { type: 'DECIMAL', value: 10000000000000000 } } }], refreshedAt: '2026-10-01T00:00:00Z' });
    expect((await previewDatasetVersion('202', { viewerFilterValues: {} })).rows[0].values.amount.value).toBe(10000000000000000);
  });

  it('preserves exact native decimal and integer strings through chart preview submission', async () => {
    const decimal = '9007199254740993.123456789012345678901234567890';
    const wire = { columns: ['amount', 'id'], rows: [{ values: {
      amount: { type: 'DECIMAL', value: decimal }, id: { type: 'INTEGER', value: '9223372036854775807' }
    } }], refreshedAt: '2026-11-08 23:00:00' };
    const fetch = mockSuccess(wire);
    const result = await previewDatasetVersion('202', { viewerFilterValues: {} });
    fetch.mockResolvedValueOnce({ ok: true, status: 200, json: async () => ({ success: true, data: {
      columns: [], categories: [], series: [], rows: [], metrics: {}
    } }) });

    await previewChartVersion('303', { expectedVersionNo: '7', filters: [], result });

    const request = JSON.parse(String(fetch.mock.calls.at(-1)?.[1]?.body));
    expect(request.result).toEqual(wire);
    expect(result.rows[0].values.amount.value).toBe(decimal);
  });

  it('accepts finite BigDecimal chart metrics and series beyond the safe integer range', async () => {
    mockSuccess({ dashboardVersionId: '202', revisionNo: 1, widgets: [{ widgetKey: 'sales', status: 'SUCCESS', cacheHit: false,
      refreshedAt: '2026-10-01T00:00:00Z', data: { columns: [], categories: ['Sales'], rows: [],
        series: [{ key: 'sales', name: 'Sales', values: [10000000000000000] }], metrics: { sales: 10000000000000000 } }
    }], requestedAt: '2026-10-01T00:00:00Z', completedAt: '2026-10-01T00:00:01Z', traceId: 'trace' });
    const result = await queryPublishedDashboard('sales', { filters: {} });
    expect(result.widgets[0].data?.series?.[0].values[0]).toBe(10000000000000000);
    expect(result.widgets[0].data?.metrics?.sales).toBe(10000000000000000);
  });

  it('rejects the old validation digest alias', async () => {
    mockSuccess({ valid: true, validatedDigest: 'digest', issues: [], validatedAt: '2026-10-01T00:00:00Z' });
    await expect(validateDatasetVersion('202', '1')).rejects.toThrow();
  });

  it('requires the dashboard name and current published grid fields', async () => {
    mockSuccess({ dashboardId: '1', dashboardCode: 'sales', dashboardVersionId: '202', revisionNo: 1, title: 'Sales',
      layout: { gridColumns: 12, rowHeight: 40, gridGap: 8 }, widgets: [], filters: [], filterBindings: [], isDefault: false, displayOrder: 0 });
    await expect(getPublishedDashboard('sales')).rejects.toThrow();
  });

  it.each([
    { columns: [{ name: 'old', type: 'STRING', sensitive: false }], categories: [], series: [], rows: [], metrics: {} },
    { columns: [], categories: [], series: [{ key: 'sales', label: 'Sales', data: [1] }], rows: [], metrics: {} },
    { columns: [], categories: [], series: [], rows: [], metrics: [{ key: 'sales', label: 'Sales', value: 1 }] }
  ])('rejects alternate chart data structures %j', async (data) => {
    mockSuccess({ dashboardVersionId: '202', revisionNo: 1, widgets: [{ widgetKey: 'sales', status: 'SUCCESS', cacheHit: true,
      refreshedAt: '2026-10-01T00:00:00Z', data }], requestedAt: '2026-10-01T00:00:00Z', completedAt: '2026-10-01T00:00:01Z', traceId: 'trace' });
    await expect(queryPublishedDashboard('sales', { filters: {} })).rejects.toThrow();
  });

  it('parses the complete published definition and its typed filter default', async () => {
    mockSuccess({ dashboardId: '1', dashboardCode: 'sales', dashboardName: 'Sales name', dashboardVersionId: '202', revisionNo: 1,
      title: 'Sales title', gridColumns: 12, rowHeight: 40, gridGap: 8, rendererSpec: { rendererType: 'GRID', rendererConfigPayload: '{}' },
      widgets: [], filters: [{ filterKey: 'date', label: 'Date', valueType: 'DATE', operator: 'EQ', required: false,
        defaultValue: { type: 'DATE', value: '2026-10-01' } }], filterBindings: [], chartsByWidgetKey: {}, isDefault: false, displayOrder: 0 });
    expect((await getPublishedDashboard('sales')).filters[0].defaultValue).toBe('2026-10-01');
  });

  it('parses multiple management filters with raw defaults in every position', async () => {
    mockSuccess({ versionId: '202', dashboardId: '1', revisionNo: 1, status: 'DRAFT', title: 'Sales',
      gridColumns: 12, rowHeight: 40, gridGap: 8, rendererType: 'GRID', rendererConfig: {}, versionNo: '1',
      widgets: [], filters: [
        { filterKey: 'region', label: 'Region', valueType: 'STRING', operator: 'EQ', required: false, defaultValue: 'EU' },
        { filterKey: 'date', label: 'Date', valueType: 'DATE', operator: 'EQ', required: false, defaultValue: '2026-10-01' }
      ], filterBindings: [] });
    expect((await getDashboardVersion('202')).filters.map((filter) => filter.defaultValue)).toEqual(['EU', '2026-10-01']);
  });

  it('parses multiple published filters with typed defaults in every position', async () => {
    mockSuccess({ dashboardId: '1', dashboardCode: 'sales', dashboardName: 'Sales name', dashboardVersionId: '202', revisionNo: 1,
      title: 'Sales title', gridColumns: 12, rowHeight: 40, gridGap: 8, rendererSpec: { rendererType: 'GRID', rendererConfigPayload: '{}' },
      widgets: [], filters: [
        { filterKey: 'region', label: 'Region', valueType: 'STRING', operator: 'EQ', required: false, defaultValue: { type: 'STRING', value: 'EU' } },
        { filterKey: 'date', label: 'Date', valueType: 'DATE', operator: 'EQ', required: false, defaultValue: { type: 'DATE', value: '2026-10-01' } }
      ], filterBindings: [], chartsByWidgetKey: {}, isDefault: false, displayOrder: 0 });
    expect((await getPublishedDashboard('sales')).filters.map((filter) => filter.defaultValue)).toEqual(['EU', '2026-10-01']);
  });

  it('rejects numeric internal IDs in responses', async () => {
    mockSuccess({ datasetId: 101, code: 'sales', name: 'Sales', enabled: true, versionNo: '1' });
    await expect(getDataset('101')).rejects.toThrow();
  });

  it('serializes Dataset parameter bindings with the backend field names', async () => {
    const fetchMock = mockSuccess(datasetVersionResponse());

    await createDataset({
      code: 'SALES_DATASET',
      name: 'Sales',
      description: 'sales dataset',
      queryVersionId: '501',
      bindings: [
        { name: 'tenant', type: 'FIXED', value: 'HK', required: true },
        { name: 'region', type: 'VIEWER_FILTER', value: 'ALL', viewerFilterKey: 'region_filter' }
      ],
      maxRows: 1000,
      queryTimeoutSeconds: 30,
      cacheTtlSeconds: 120
    });

    expect(lastBody(fetchMock)).toEqual({
      code: 'SALES_DATASET',
      name: 'Sales',
      description: 'sales dataset',
      queryVersionId: '501',
      bindings: [
        {
          parameterName: 'tenant',
          bindingType: 'FIXED',
          fixedValue: { type: 'STRING', value: 'HK' },
          required: true
        },
        {
          parameterName: 'region',
          bindingType: 'VIEWER_FILTER',
          viewerFilterKey: 'region_filter',
          required: false,
          defaultValue: { type: 'STRING', value: 'ALL' }
        }
      ],
      maxRows: 1000,
      queryTimeoutSeconds: 30,
      cacheTtlSeconds: 120
    });
  });

  it('serializes Dataset draft updates with backend binding fields', async () => {
    const fetchMock = mockSuccess(datasetVersionResponse());

    await updateDatasetDraft('202', {
      expectedVersionNo: '8',
      queryVersionId: '501',
      bindings: [
        { name: 'region', type: 'VIEWER_FILTER', value: null, viewerFilterKey: 'region_filter' }
      ],
      maxRows: 500,
      queryTimeoutSeconds: 15,
      cacheTtlSeconds: 60
    });

    expect(lastBody(fetchMock)).toEqual({
      expectedVersionNo: '8',
      queryVersionId: '501',
      bindings: [
        {
          parameterName: 'region',
          bindingType: 'VIEWER_FILTER',
          viewerFilterKey: 'region_filter',
          required: false
        }
      ],
      maxRows: 500,
      queryTimeoutSeconds: 15,
      cacheTtlSeconds: 60
    });
  });
});

function mockSuccess(data: unknown) {
  const fetchMock = vi.fn().mockResolvedValue({
    ok: true,
    json: async () => ({
      success: true,
      data
    })
  });
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

function lastBody(fetchMock: ReturnType<typeof vi.fn>) {
  return JSON.parse(String(fetchMock.mock.calls.at(-1)?.[1]?.body));
}

function datasetVersionResponse() {
  return {
    versionId: '202',
    datasetId: '101',
    revisionNo: 1,
    status: 'DRAFT',
    queryVersionId: '501',
    parameterSchemaSnapshot: '{"type":"object","properties":{}}',
    outputSchemaSnapshot: '[]',
    bindings: [],
    maxRows: 1000,
    queryTimeoutSeconds: 30,
    cacheTtlSeconds: 120,
    versionNo: '8',
    validation: null
  };
}
