import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import * as api from '../../../shared/api/biApi';
import { DatasetEditor } from '../dataset-editor/DatasetEditor';
import { ChartEditor } from '../chart-editor/ChartEditor';
import { DashboardDesigner } from '../dashboard-designer/DashboardDesigner';
import { DimensionEditor } from '../semantic-editor/DimensionEditor';
import { MetricEditor } from '../semantic-editor/MetricEditor';

const permissions = { canRead: true, canWrite: true, canPublish: true };
const page = { items: [], pageNo: 1, pageSize: 50, total: 0, totalPages: 0, hasNext: false };
const dataset = { versionId: '201', datasetId: '101', revisionNo: 1, status: 'PUBLISHED' as const, queryVersionId: '401', parameterSchemaSnapshot: '{"type":"object","properties":{}}', outputSchemaSnapshot: '[{"name":"amount","type":"DECIMAL"}]', bindings: [], maxRows: 100, queryTimeoutSeconds: 10, cacheTtlSeconds: 60, versionNo: '3' };
const metric = { versionId: '601', metricId: '602', datasetId: '101', datasetVersionId: '201', revisionNo: 1, status: 'PUBLISHED' as const, sourceColumn: 'amount', aggregation: 'SUM' as const, resultType: 'DECIMAL' as const, emptyValuePolicy: 'ZERO' as const, versionNo: '3' };
const chart = { versionId: '501', chartId: '502', datasetVersionId: '201', revisionNo: 1, status: 'DRAFT' as const, chartType: 'TABLE' as const, dimensions: [], metrics: [{ metricVersionId: '601', role: 'TABLE_COLUMN' as const, orderNo: 0 }], versionNo: '3' };
const dashboard = { versionId: '701', dashboardId: '702', revisionNo: 1, status: 'DRAFT' as const, title: 'Existing title', gridColumns: 12, rowHeight: 40, gridGap: 12, renderer: { rendererType: 'GRID' as const, rendererConfig: {} }, widgets: [{ widgetKey: 'existing', chartVersionId: '501', x: 0, y: 1, w: 6, h: 3, minW: 1, minH: 1 }], filters: [], filterBindings: [], versionNo: '3' };
const cases = [
  ['Dataset', DatasetEditor, { ...dataset, status: 'DRAFT' as const }, '101'],
  ['Chart', ChartEditor, chart, '502'],
  ['Dashboard', DashboardDesigner, dashboard, '702']
] as const;

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (error: Error) => void;
  const promise = new Promise<T>((done, fail) => { resolve = done; reject = fail; });
  return { promise, resolve, reject };
}

function prepare() {
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.spyOn(api, 'listPublishedQueryCatalog').mockResolvedValue([{ queryId: '402', queryCode: 'Existing query', queryVersionId: '401', queryVersionDigest: 'digest', dataSourceId: '403', dataSourceVersionId: '404', dataScopeResourceCode: 'data-exchange:query', dataScopeEnforcement: 'SQL_GUARD', maxRows: 100, queryTimeoutSeconds: 10 }]);
  vi.spyOn(api, 'listDatasets').mockResolvedValue(page);
  vi.spyOn(api, 'listDimensions').mockResolvedValue(page);
  vi.spyOn(api, 'listMetrics').mockResolvedValue(page);
  vi.spyOn(api, 'listCharts').mockResolvedValue(page);
  vi.spyOn(api, 'getDatasetVersion').mockResolvedValue(dataset);
  vi.spyOn(api, 'getMetricVersion').mockResolvedValue(metric);
}

function expectLocked() {
  for (const label of ['保存草稿', '校验', '预览', '发布']) expect(screen.getByRole('button', { name: label })).toBeDisabled();
}

describe('BI existing-version initial readiness', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

  it.each(cases)('%s locks the existing route until its version, metadata and bound resources are complete', async (kind, Component, version, rootId) => {
    prepare();
    const versionLoad = deferred<typeof version>();
    const rootLoad = deferred<never>();
    const metricLoad = deferred<typeof metric>();
    const readVersion = vi.spyOn(api, `get${kind}Version`).mockReturnValue(versionLoad.promise as never);
    const readRoot = vi.spyOn(api, `get${kind}`).mockReturnValue(rootLoad.promise);
    if (kind === 'Chart') vi.mocked(api.getMetricVersion).mockReturnValue(metricLoad.promise);
    const create = vi.spyOn(api, `create${kind}`);
    const metadata = vi.spyOn(api, `update${kind}Metadata`).mockResolvedValue(undefined);
    const saved = vi.fn();
    render(<Component embedded versionId={version.versionId} permissions={permissions} onSaved={saved} />);
    await waitFor(() => expect(readVersion).toHaveBeenCalled());
    const label = kind === 'Dashboard' ? 'Dashboard 名称' : '名称';
    expect(screen.getByLabelText(label)).toBeDisabled();
    expectLocked();
    await userEvent.setup().type(screen.getByLabelText(label), 'must not be overwritten');
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    expect(create).not.toHaveBeenCalled();
    await act(async () => versionLoad.resolve(version));
    await waitFor(() => expect(readRoot).toHaveBeenCalled());
    expect(screen.getByLabelText(label)).toBeDisabled();
    expectLocked();
    await act(async () => rootLoad.resolve({ code: 'existing', name: 'Loaded existing', description: 'Native description', versionNo: '7' } as never));
    if (kind === 'Chart') {
      await waitFor(() => expect(api.getMetricVersion).toHaveBeenCalled());
      expect(screen.getByLabelText(label)).toBeDisabled();
      expectLocked();
      await act(async () => metricLoad.resolve(metric));
    }
    await waitFor(() => expect(screen.getByLabelText(label)).toBeEnabled());
    expect(screen.getByLabelText(label)).toHaveValue('Loaded existing');
    await userEvent.setup().type(screen.getByLabelText(label), ' edited');
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(saved).toHaveBeenCalledOnce());
    expect(metadata).toHaveBeenCalledWith(rootId, { name: 'Loaded existing edited', description: 'Native description', expectedVersionNo: '7' });
    expect(create).not.toHaveBeenCalled();
  });

  it.each(cases)('%s retains a failed existing read as an error and never falls back to create', async (kind, Component, version) => {
    prepare();
    const load = deferred<never>();
    const read = vi.spyOn(api, `get${kind}Version`).mockReturnValue(load.promise);
    const create = vi.spyOn(api, `create${kind}`);
    render(<Component embedded versionId={version.versionId} permissions={permissions} />);
    await waitFor(() => expect(read).toHaveBeenCalled());
    await act(async () => load.reject(new Error('Native existing-version read unavailable')));
    expect(await screen.findByText('Native existing-version read unavailable')).toBeInTheDocument();
    expect(screen.getByLabelText(kind === 'Dashboard' ? 'Dashboard 名称' : '名称')).toBeDisabled();
    expectLocked();
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    expect(create).not.toHaveBeenCalled();
  });

  it.each(['Dimension', 'Metric'] as const)('%s does not use a supplied Dataset to expose an incomplete existing route', async kind => {
    prepare();
    const load = deferred<never>();
    vi.spyOn(api, `get${kind}Version`).mockReturnValue(load.promise);
    const create = vi.spyOn(api, `create${kind}`);
    const Component = kind === 'Dimension' ? DimensionEditor : MetricEditor;
    render(<Component embedded versionId="901" datasetVersion={dataset} permissions={permissions} />);
    const name = screen.queryByLabelText('名称');
    if (name) expect(name).toBeDisabled();
    await act(async () => load.reject(new Error('Native semantic read unavailable')));
    expect(await screen.findByRole('alert')).toHaveTextContent('Native semantic read unavailable');
    expect(create).not.toHaveBeenCalled();
  });

  it.each(cases)('%s still allows entry on a new route while its catalogs load', async (_kind, Component) => {
    prepare();
    render(<Component embedded permissions={permissions} />);
    const label = _kind === 'Dashboard' ? 'Dashboard 名称' : '名称';
    expect(screen.getByLabelText(label)).toBeEnabled();
    await userEvent.setup().type(screen.getByLabelText(label), 'New resource');
    expect(screen.getByLabelText(label)).toHaveValue('New resource');
  });
});


const semanticCases = [
  ['Dimension', DimensionEditor, { versionId: '301', dimensionId: '302', datasetId: '101', datasetVersionId: '201', revisionNo: 1, status: 'DRAFT' as const, sourceColumn: 'amount', valueType: 'DECIMAL' as const, semanticType: 'CATEGORY' as const, temporalSemantics: 'ISO_V1', timeGranularities: [], filterOperators: ['EQ' as const], versionNo: '3' }, '302'],
  ['Metric', MetricEditor, { ...metric, status: 'DRAFT' as const }, '602']
] as const;

describe('BI read recovery', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

  it.each([...cases, ...semanticCases])('%s retries the original read without creating or saving', async (kind, Component, version, rootId) => {
    prepare();
    const load = deferred<never>();
    const read = vi.spyOn(api, `get${kind}Version`)
      .mockRejectedValueOnce(new Error('版本读取中断'))
      .mockResolvedValue(version as never);
    const root = vi.spyOn(api, `get${kind}`).mockReturnValue(load.promise);
    const create = vi.spyOn(api, `create${kind}`);
    const update = vi.spyOn(api, `update${kind}Draft`);
    render(<Component embedded versionId={version.versionId} permissions={permissions} />);
    await screen.findByText('版本读取中断');
    await userEvent.setup().click(screen.getByRole('button', { name: '重试' }));
    await waitFor(() => expect(root).toHaveBeenCalledWith(rootId));
    expect(read.mock.calls).toEqual([[version.versionId], [version.versionId]]);
    expect(screen.queryByText('版本读取中断')).not.toBeInTheDocument();
    const save = screen.queryByRole('button', { name: '保存草稿' });
    if (save) expect(save).toBeDisabled();
    await act(async () => load.resolve({ code: 'existing', name: '恢复的版本', versionNo: '7' } as never));
    await waitFor(() => expect(screen.getByDisplayValue('恢复的版本')).toBeEnabled());
    expect(screen.queryByRole('button', { name: '重试' })).not.toBeInTheDocument();
    expect(create).not.toHaveBeenCalled();
    expect(update).not.toHaveBeenCalled();
  });

  it('preserves typed metadata across catalog retries on create', async () => {
    prepare();
    vi.mocked(api.listPublishedQueryCatalog).mockRejectedValueOnce(new Error('目录暂不可用'));
    const user = userEvent.setup();
    render(<DatasetEditor embedded permissions={permissions} />);
    await screen.findByText('目录暂不可用');
    await user.type(screen.getByLabelText('名称'), '新数据集');
    await user.click(screen.getByRole('button', { name: '重试' }));
    await waitFor(() => expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled());
    expect(screen.getByLabelText('名称')).toHaveValue('新数据集');
    expect(api.listPublishedQueryCatalog).toHaveBeenCalledTimes(2);
  });
});

describe('native BI immutable-version editor controls', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });
  it.each([...cases, ...semanticCases].flatMap(([kind, Component, version, rootId]) => (['PUBLISHED', 'ARCHIVED'] as const).map(status => ({ kind, Component, version, rootId, status }))))('$kind $status keeps definition immutable while allowing root metadata maintenance', async ({ kind, Component, version, rootId, status }) => {
    prepare();
    const native = { ...version, status };
    vi.spyOn(api, `get${kind}Version`).mockResolvedValue(native as never);
    vi.spyOn(api, `get${kind}`).mockResolvedValue({ code: 'existing', name: 'Existing metadata', description: 'Native description', versionNo: '7' } as never);
    const update = vi.spyOn(api, `update${kind}Draft`);
    const metadata = vi.spyOn(api, `update${kind}Metadata`).mockResolvedValue(undefined);
    const create = vi.spyOn(api, `create${kind}`);
    const saved = vi.fn();
    const draftPreview = kind === 'Dataset' ? vi.spyOn(api, 'previewDatasetVersion') : undefined;
    const publishedPreview = kind === 'Dataset' ? vi.spyOn(api, 'previewPublishedDatasetVersion').mockResolvedValue({ columns: [], rows: [], refreshedAt: '2026-11-08 23:00:00' }) : undefined;
    render(<Component embedded versionId={version.versionId} permissions={permissions} onSaved={saved} />);
    await screen.findByDisplayValue('Existing metadata');
    const name = screen.getByLabelText(kind === 'Dashboard' ? 'Dashboard 名称' : '名称');
    await waitFor(() => expect(name).toBeEnabled());
    if (kind === 'Dataset') {
      fireEvent.click(screen.getByText('高级设置'));
      expect(screen.getByLabelText('最大行数')).toBeDisabled();
    } else {
      const definitionLabel = kind === 'Dashboard' ? 'Widget 标题' : kind === 'Chart' ? '图表类型' : kind === 'Dimension' ? '来源列' : '聚合方式';
      expect(kind === 'Dashboard' ? screen.getByLabelText(definitionLabel) : screen.getByRole('combobox', { name: definitionLabel })).toBeDisabled();
    }
    expect(screen.getByRole('button', { name: '校验' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    if (kind === 'Dataset') {
      await userEvent.setup().click(screen.getByRole('button', { name: '预览' }));
      await waitFor(() => expect(publishedPreview).toHaveBeenCalledWith(version.versionId, { viewerFilterValues: {} }));
      expect(draftPreview).not.toHaveBeenCalled();
    } else if (kind === 'Chart' || kind === 'Dashboard') expect(screen.getByRole('button', { name: '预览' })).toBeDisabled();
    const notice = screen.getByText(/版本定义只读/);
    expect(notice).toHaveTextContent(`版本 ${version.revisionNo} ${status === 'PUBLISHED' ? '已发布' : '已归档'}`);
    expect(notice).not.toHaveFocus();
    await userEvent.setup().type(name, ' edited');
    fireEvent.click(screen.getByRole('button', { name: '保存信息' }));
    await waitFor(() => expect(saved).toHaveBeenCalledOnce());
    expect(metadata).toHaveBeenCalledWith(rootId, { name: 'Existing metadata edited', description: 'Native description', expectedVersionNo: '7' });
    expect(update).not.toHaveBeenCalled();
    expect(create).not.toHaveBeenCalled();
  });
});
