import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import * as api from '../../../shared/api/biApi';
import { DatasetEditor } from '../dataset-editor/DatasetEditor';
import { DimensionEditor } from '../semantic-editor/DimensionEditor';
import { MetricEditor } from '../semantic-editor/MetricEditor';
import { ChartEditor } from '../chart-editor/ChartEditor';
import { registerDashboardRenderer } from '../dashboard-viewer/dashboardRenderers';
import { DashboardDesigner } from '../dashboard-designer/DashboardDesigner';

const permissions = { canRead: true, canWrite: true, canPublish: true };
const root = { code: 'native_code', name: 'Native name', description: 'Root description', enabled: true, versionNo: '9007199254740993' };
const validation = { valid: true, contentDigest: 'digest', validatedAt: '2026-11-14T02:00:00Z', issues: [] };
const dataset = {
  validation,
  versionId: '201', datasetId: '101', revisionNo: 2, status: 'PUBLISHED' as const, queryVersionId: '401',
  parameterSchemaSnapshot: '{"type":"object","properties":{"minimum":{"type":"number"},"region":{"type":"string"}},"required":["minimum"]}',
  outputSchemaSnapshot: '[{"name":"region","type":"STRING"},{"name":"area","type":"STRING"},{"name":"amount","type":"DECIMAL"},{"name":"tax","type":"DECIMAL"}]',
  bindings: [{ name: 'minimum', type: 'FIXED' as const, value: '9007199254740993.123456789', required: true },
    { name: 'region', type: 'VIEWER_FILTER' as const, viewerFilterKey: 'selected_region', value: 'HK', required: false }],
  maxRows: 77, queryTimeoutSeconds: 9, cacheTtlSeconds: 180, versionNo: '4'
};
const dimension = {
  validation,
  versionId: '301', dimensionId: '302', datasetId: '101', datasetVersionId: '201', revisionNo: 2,
  status: 'DRAFT' as const, sourceColumn: 'region', valueType: 'STRING' as const, semanticType: 'CATEGORY' as const,
  filterOperators: ['EQ' as const, 'IN' as const, 'IS_NULL' as const], timeGranularities: [], temporalSemantics: 'ISO_V1',
  nullLabel: 'Unknown region', displayFormat: 'region:{value}', defaultSort: 'DESC', versionNo: '4'
};
const metric = {
  validation,
  versionId: '501', metricId: '502', datasetId: '101', datasetVersionId: '201', revisionNo: 2,
  status: 'DRAFT' as const, sourceColumn: 'amount', aggregation: 'AVG' as const, resultType: 'DECIMAL' as const,
  emptyValuePolicy: 'NULL' as const, displayFormat: '#,##0.000', currencyOrUnit: 'USD', versionNo: '4'
};
const chart = {
  validation,
  versionId: '601', chartId: '602', datasetVersionId: '201', revisionNo: 2, status: 'DRAFT' as const, chartType: 'BAR' as const,
  dimensions: [{ dimensionVersionId: '301', role: 'CATEGORY' as const, orderNo: 0 }, { dimensionVersionId: '303', role: 'SERIES' as const, orderNo: 1 }],
  metrics: [{ metricVersionId: '501', role: 'VALUE' as const, orderNo: 0 }, { metricVersionId: '503', role: 'VALUE' as const, orderNo: 1 }],
  style: { legend: false, tooltip: true, labels: true, colors: ['#123ABC'], decimalScale: 5 },
  sort: { target: 'METRIC' as const, bindingOrder: 1, direction: 'DESC' as const, nullOrder: 'FIRST' as const }, topN: 17, versionNo: '4'
};
const dashboard = {
  validation,
  versionId: '701', dashboardId: '702', revisionNo: 2, status: 'DRAFT' as const, title: 'Independent title', subtitle: 'Quarterly',
  description: 'Version description', viewPermissionCode: 'analytics:view', gridColumns: 12, rowHeight: 49, gridGap: 13,
  renderer: { rendererType: 'GRID' as const, rendererConfig: {} },
  widgets: [{ widgetKey: 'native', chartVersionId: '601', x: 0, y: 2, w: 6, h: 5, minW: 3, minH: 2, visible: false, refreshSeconds: 31 }],
  filters: [{ filterKey: 'minimum', label: 'Minimum', valueType: 'DECIMAL', operator: 'GTE', required: true, defaultValue: '123.456789' },
    { filterKey: 'region', label: 'Region', valueType: 'STRING', operator: 'EQ', required: false, defaultValue: 'HK' }],
  filterBindings: [{ filterKey: 'region', widgetKey: 'native', chartVersionId: '601', dimensionVersionId: '301' }], versionNo: '4'
};
const page = { items: [], pageNo: 1, pageSize: 50, total: 0, totalPages: 0, hasNext: false };
const cases = [
  ['Dataset', DatasetEditor, '201', '101', { ...dataset, status: 'DRAFT' as const }, 'expectedDatasetVersionNo'],
  ['Dimension', DimensionEditor, '301', '302', dimension, 'expectedDimensionVersionNo'],
  ['Metric', MetricEditor, '501', '502', metric, 'expectedMetricVersionNo'],
  ['Chart', ChartEditor, '601', '602', chart, 'expectedChartVersionNo'],
  ['Dashboard', DashboardDesigner, '701', '702', dashboard, 'expectedDashboardVersionNo']
] as const;

function prepare(kind: string) {
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.spyOn(api, 'listPublishedQueryCatalog').mockResolvedValue([{ queryId: '402', queryCode: 'Native query', queryVersionId: '401', queryVersionDigest: 'digest', dataSourceId: '403', dataSourceVersionId: '404', dataScopeResourceCode: 'data-exchange:query', dataScopeEnforcement: 'SQL_GUARD', parameterSchemaSnapshot: dataset.parameterSchemaSnapshot, outputSchemaSnapshot: dataset.outputSchemaSnapshot, maxRows: 100, queryTimeoutSeconds: 10 }]);
  vi.spyOn(api, 'getDatasetVersion').mockResolvedValue(dataset);
  vi.spyOn(api, 'getDataset').mockResolvedValue({ ...root, datasetId: '101' });
  vi.spyOn(api, 'getDimensionVersion').mockImplementation(async id => ({ ...dimension, status: kind === 'Dimension' ? 'DRAFT' : 'PUBLISHED', versionId: id, dimensionId: id === '303' ? '304' : '302' }));
  vi.spyOn(api, 'getDimension').mockResolvedValue({ ...root, dimensionId: '302', datasetId: '101' });
  vi.spyOn(api, 'getMetricVersion').mockImplementation(async id => ({ ...metric, status: kind === 'Metric' ? 'DRAFT' : 'PUBLISHED', versionId: id, metricId: id === '503' ? '504' : '502' }));
  vi.spyOn(api, 'getMetric').mockResolvedValue({ ...root, metricId: '502', datasetId: '101' });
  vi.spyOn(api, 'getChartVersion').mockResolvedValue({ ...chart, status: kind === 'Chart' ? 'DRAFT' : 'PUBLISHED' });
  vi.spyOn(api, 'getChart').mockResolvedValue({ ...root, chartId: '602' });
  vi.spyOn(api, 'getDashboardVersion').mockResolvedValue(dashboard);
  vi.spyOn(api, 'getDashboard').mockResolvedValue({ ...root, dashboardId: '702', isDefault: false, displayOrder: 12 });
  vi.spyOn(api, 'listDatasets').mockResolvedValue(page);
  vi.spyOn(api, 'listDimensions').mockResolvedValue(page);
  vi.spyOn(api, 'listMetrics').mockResolvedValue(page);
  vi.spyOn(api, 'listCharts').mockResolvedValue(page);
}

describe('native BI editor metadata checkpoints', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

  it.each(cases)('%s preserves the entire pinned definition through metadata failure, retry and publish', async (kind, Component, versionId, rootId, native, publishRootKey) => {
    prepare(kind);
    const update = vi.spyOn(api, `update${kind}Draft`);
    const metadata = vi.spyOn(api, `update${kind}Metadata`).mockRejectedValueOnce(new Error('root CAS rejected')).mockResolvedValue(undefined);
    const publish = vi.spyOn(api, `publish${kind}Version`).mockResolvedValue({ ...native, status: 'PUBLISHED', versionNo: '5' } as never);
    const saved = vi.fn();
    if (kind === 'Dataset') vi.mocked(api.getDatasetVersion).mockResolvedValue({ ...dataset, status: 'DRAFT' });
    render(<Component embedded versionId={versionId} permissions={permissions} onSaved={saved} />);
    await screen.findByDisplayValue('Native name');
    if (kind === 'Chart') await waitFor(() => expect(screen.getByRole('button', { name: '发布' })).toBeEnabled());
    const nameLabel = kind === 'Dashboard' ? 'Dashboard 名称' : '名称';
    const descriptionLabel = kind === 'Dashboard' ? 'Dashboard 描述' : '描述';
    expect(screen.getByLabelText(kind === 'Dashboard' ? 'Dashboard 编码' : '编码')).toBeDisabled();
    fireEvent.change(screen.getByLabelText(nameLabel), { target: { value: 'Saved root name' } });
    fireEvent.change(screen.getByLabelText(descriptionLabel), { target: { value: 'Saved root description' } });
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('root CAS rejected');
    expect(saved).not.toHaveBeenCalled();
    expect(screen.getByLabelText(descriptionLabel)).toHaveValue('Saved root description');
    expect(screen.getByRole('button', { name: '校验' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    expect(update).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(saved).toHaveBeenCalledWith(native));
    expect(update).not.toHaveBeenCalled();
    expect(metadata).toHaveBeenLastCalledWith(rootId, { name: 'Saved root name', description: 'Saved root description', expectedVersionNo: '9007199254740993' });
    fireEvent.click(screen.getByRole('button', { name: '发布' }));
    await waitFor(() => expect(publish).toHaveBeenCalledWith(versionId, { expectedVersionNo: '4', [publishRootKey]: '9007199254740994' }));
    await waitFor(() => expect(screen.getByLabelText(nameLabel)).toBeEnabled());
    fireEvent.change(screen.getByLabelText(descriptionLabel), { target: { value: 'Description after publish' } });
    fireEvent.click(screen.getByRole('button', { name: '保存信息' }));
    await waitFor(() => expect(metadata).toHaveBeenLastCalledWith(rootId, { name: 'Saved root name', description: 'Description after publish', expectedVersionNo: '9007199254740995' }));
    expect(update).not.toHaveBeenCalled();
    await act(async () => {});
  });
  it.each(cases)('%s retains nondefault native fields when saving a supported definition edit plus root metadata', async (kind, Component, versionId, rootId, native) => {
    prepare(kind);
    const update = vi.spyOn(api, `update${kind}Draft`).mockResolvedValue({ ...native, versionNo: '5' } as never);
    const metadata = vi.spyOn(api, `update${kind}Metadata`).mockResolvedValue(undefined);
    const saved = vi.fn();
    if (kind === 'Dataset') vi.mocked(api.getDatasetVersion).mockResolvedValue({ ...dataset, status: 'DRAFT' });
    render(<Component embedded versionId={versionId} permissions={permissions} onSaved={saved} />);
    await screen.findByDisplayValue('Native name');
    const nameLabel = kind === 'Dashboard' ? 'Dashboard 名称' : '名称';
    fireEvent.change(screen.getByLabelText(nameLabel), { target: { value: 'Combined name' } });
    const user = userEvent.setup();
    if (kind === 'Dataset') {
      fireEvent.click(screen.getByText('高级设置'));
      fireEvent.change(screen.getByLabelText('最大行数'), { target: { value: '78' } });
    } else if (kind === 'Dashboard') {
      fireEvent.change(screen.getByLabelText('Widget 标题'), { target: { value: 'Explicit new title' } });
    } else {
      const label = kind === 'Chart' ? '图表类型' : '来源列';
      const option = kind === 'Chart' ? 'LINE' : kind === 'Dimension' ? 'area' : 'tax';
      await user.click(screen.getByRole('combobox', { name: label }));
      await user.click(await screen.findByText(option, { selector: '.ant-select-item-option-content' }));
    }
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(saved).toHaveBeenCalledOnce());
    expect(metadata).toHaveBeenCalledWith(rootId, { name: 'Combined name', description: 'Root description', expectedVersionNo: '9007199254740993' });
    const payload = vi.mocked(update).mock.calls[0][1];
    expect(payload).toMatchObject({ expectedVersionNo: '4' });
    if (kind === 'Dataset') expect(payload).toMatchObject({ queryVersionId: '401', maxRows: 78, queryTimeoutSeconds: 9, cacheTtlSeconds: 180,
      bindings: [{ name: 'minimum', type: 'FIXED', value: '9007199254740993.123456789', required: true, scalarType: 'DECIMAL' },
        { name: 'region', type: 'VIEWER_FILTER', viewerFilterKey: 'selected_region', value: 'HK', required: false, scalarType: 'STRING' }] });
    if (kind === 'Dimension') expect(payload).toMatchObject({ sourceColumn: 'area', filterOperators: dimension.filterOperators, nullLabel: dimension.nullLabel, displayFormat: dimension.displayFormat, defaultSort: dimension.defaultSort });
    if (kind === 'Metric') expect(payload).toMatchObject({ sourceColumn: 'tax', emptyValuePolicy: 'NULL', displayFormat: metric.displayFormat, currencyOrUnit: 'USD' });
    if (kind === 'Chart') expect(payload).toMatchObject({ chartType: 'LINE', topN: 17, style: chart.style, sort: chart.sort,
      dimensions: [{ dimensionVersionId: '301', role: 'CATEGORY' }, { dimensionVersionId: '303', role: 'SERIES' }],
      metrics: [{ metricVersionId: '501', role: 'VALUE' }, { metricVersionId: '503', role: 'VALUE' }] });
    if (kind === 'Dashboard') expect(payload).toMatchObject({ title: dashboard.title, subtitle: dashboard.subtitle, versionDescription: dashboard.description, viewPermissionCode: dashboard.viewPermissionCode,
      layout: { gridColumns: 12, rowHeight: 49, gridGap: 13 }, renderer: dashboard.renderer, filters: dashboard.filters, filterBindings: dashboard.filterBindings,
      widgets: [{ ...dashboard.widgets[0], titleOverride: 'Explicit new title' }] });
  });

  it.each(cases.filter(([kind]) => kind !== 'Dataset'))('%s refreshes the draft CAS after native validation while retaining the root CAS', async (kind, Component, versionId, _rootId, native, publishRootKey) => {
    prepare(kind);
    const validation = { valid: true, contentDigest: 'native-digest', issues: [], validatedAt: '2026-11-08 23:00:00' };
    vi.spyOn(api, `validate${kind}Version`).mockResolvedValue(validation);
    const publish = vi.spyOn(api, `publish${kind}Version`).mockResolvedValue({ ...native, status: 'PUBLISHED', versionNo: '6' } as never);
    render(<Component embedded versionId={versionId} permissions={permissions} />);
    await screen.findByDisplayValue('Native name');
    vi.spyOn(api, `get${kind}Version`).mockResolvedValue({ ...native, validation, versionNo: '5' } as never);
    fireEvent.click(screen.getByRole('button', { name: '校验' }));
    await screen.findByText('校验通过');
    await waitFor(() => expect(screen.getByRole('button', { name: '发布' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: '发布' }));
    await waitFor(() => expect(publish).toHaveBeenCalledWith(versionId, { expectedVersionNo: '5', [publishRootKey]: '9007199254740993' }));
  });

  it('renames a Widget atomically across native filter bindings and registered CUSTOM renderer slots', async () => {
    prepare('Dashboard');
    const unregister = registerDashboardRenderer({ rendererKey: 'NATIVE_RENAME_TEST', contractVersion: 'v1', label: 'Native layout', dataSlots: [{ slotKey: 'main', label: 'Main', required: true }], optionFields: [{ optionKey: 'density', label: 'Density' }], render: () => null });
    const renderer = { rendererType: 'CUSTOM' as const, rendererKey: 'NATIVE_RENAME_TEST', rendererConfig: { slots: { main: 'native' }, options: { density: 'dense' } } };
    vi.mocked(api.getDashboardVersion).mockResolvedValue({ ...dashboard, renderer });
    const update = vi.spyOn(api, 'updateDashboardDraft').mockResolvedValue({ ...dashboard, renderer, versionNo: '5' });
    const saved = vi.fn();
    try {
      render(<DashboardDesigner embedded versionId="701" permissions={permissions} onSaved={saved} />);
      await screen.findByDisplayValue('Native name');
      fireEvent.change(screen.getByLabelText('Widget key'), { target: { value: 'renamed' } });
      fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
      await waitFor(() => expect(saved).toHaveBeenCalledOnce());
      expect(update).toHaveBeenCalledWith('701', expect.objectContaining({
        widgets: [expect.objectContaining({ widgetKey: 'renamed', chartVersionId: '601', minW: 3, minH: 2, visible: false, y: 2 })],
        filterBindings: [{ ...dashboard.filterBindings[0], widgetKey: 'renamed' }],
        renderer: { ...renderer, rendererConfig: { slots: { main: 'renamed' }, options: { density: 'dense' } } }
      }));
    } finally { unregister(); }
  });

  it.each([true, false])('replaces a bound Widget Chart only when its exact dimension pin remains compatible (%s)', async compatible => {
    prepare('Dashboard');
    vi.mocked(api.listCharts).mockResolvedValue({ ...page, total: 1, items: [{ chartId: '802', code: 'new_chart', name: 'Replacement', currentPublishedVersionId: '801', enabled: true, versionNo: '1' }] });
    vi.mocked(api.getChartVersion).mockResolvedValue({ ...chart, chartId: '802', versionId: '801', status: 'PUBLISHED', dimensions: compatible ? chart.dimensions : [] });
    const update = vi.spyOn(api, 'updateDashboardDraft').mockResolvedValue({ ...dashboard, versionNo: '5' });
    const saved = vi.fn();
    render(<DashboardDesigner embedded versionId="701" permissions={permissions} onSaved={saved} />);
    await screen.findByDisplayValue('Native name');
    const user = userEvent.setup();
    await user.click(screen.getByRole('combobox', { name: 'Chart' }));
    await user.click(await screen.findByText('Replacement (new_chart)', { selector: '.ant-select-item-option-content' }));
    if (!compatible) {
      expect(await screen.findByRole('alert')).toHaveTextContent('已绑定筛选器不兼容');
      expect(screen.getByLabelText('Widget key')).toHaveValue('native');
      fireEvent.change(screen.getByLabelText('Widget 标题'), { target: { value: 'Other edits still work' } });
    }
    await waitFor(() => expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(saved).toHaveBeenCalledOnce());
    expect(api.getDatasetVersion).not.toHaveBeenCalled();
    expect(update).toHaveBeenCalledWith('701', expect.objectContaining({
      widgets: [expect.objectContaining({ widgetKey: 'native', chartVersionId: compatible ? '801' : '601' })],
      filterBindings: [{ ...dashboard.filterBindings[0], chartVersionId: compatible ? '801' : '601' }]
    }));
  });

  it('applies the native grid collision adjustment after an explicit side-panel resize, while preserving untouched initial coordinates', async () => {
    prepare('Dashboard');
    const rich = { ...dashboard, widgets: [dashboard.widgets[0], { ...dashboard.widgets[0], widgetKey: 'following', y: 7, h: 3 }] };
    vi.mocked(api.getDashboardVersion).mockResolvedValue(rich);
    const update = vi.spyOn(api, 'updateDashboardDraft').mockResolvedValue({ ...rich, versionNo: '5' });
    const saved = vi.fn();
    render(<DashboardDesigner embedded versionId="701" permissions={permissions} onSaved={saved} />);
    await screen.findByDisplayValue('Native name');
    expect(screen.getByLabelText('起始行')).toHaveValue('2');
    fireEvent.change(screen.getByLabelText('高度'), { target: { value: '8' } });
    await waitFor(() => expect(screen.getByLabelText('高度')).toHaveValue('8'));
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(saved).toHaveBeenCalledOnce());
    const widgets = update.mock.calls[0][1].widgets;
    const first = widgets.find(widget => widget.widgetKey === 'native')!;
    const following = widgets.find(widget => widget.widgetKey === 'following')!;
    expect(first.h).toBe(8);
    expect(following.y).toBeGreaterThanOrEqual(first.y + first.h);
    expect(first.minW).toBe(3);
    expect(following.refreshSeconds).toBe(31);
  });

  it.each([true, false])('preserves query parameter bindings on Chart replacement only for the same immutable Dataset pin (%s)', async compatible => {
    prepare('Dashboard');
    const filter = { filterKey: 'selected_region', label: 'Region', valueType: 'STRING', operator: 'EQ', required: false, defaultValue: 'HK' };
    const binding = { filterKey: 'selected_region', widgetKey: 'native', chartVersionId: '601', queryParameterName: 'region' };
    const native = { ...dashboard, filters: [filter], filterBindings: [binding] };
    vi.mocked(api.getDashboardVersion).mockResolvedValue(native);
    vi.mocked(api.listCharts).mockResolvedValue({ ...page, total: 1, items: [{ chartId: '802', code: 'replacement', name: 'Replacement', currentPublishedVersionId: '801', enabled: true, versionNo: '1' }] });
    vi.mocked(api.getChartVersion).mockImplementation(async id => ({ ...chart, versionId: id, status: 'PUBLISHED', datasetVersionId: id === '801' && !compatible ? '202' : '201' }));
    const update = vi.spyOn(api, 'updateDashboardDraft').mockResolvedValue({ ...native, versionNo: '5' });
    const saved = vi.fn();
    render(<DashboardDesigner embedded versionId="701" permissions={permissions} onSaved={saved} />);
    await screen.findByDisplayValue('Native name');
    const user = userEvent.setup();
    await user.click(screen.getByRole('combobox', { name: 'Chart' }));
    await user.click(await screen.findByText('Replacement (replacement)', { selector: '.ant-select-item-option-content' }));
    if (!compatible) {
      expect(await screen.findByRole('alert')).toHaveTextContent('已绑定筛选器不兼容');
      fireEvent.change(screen.getByLabelText('Widget 标题'), { target: { value: 'Other edit' } });
    }
    await waitFor(() => expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled());
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(saved).toHaveBeenCalledOnce());
    expect(update).toHaveBeenCalledWith('701', expect.objectContaining({ filterBindings: [{ ...binding, chartVersionId: compatible ? '801' : '601' }] }));
    expect(api.getDatasetVersion).not.toHaveBeenCalled();
  });

});
