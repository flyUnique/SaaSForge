import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { BiDatasetVersion } from '../../../entities/bi/catalogTypes';
import type { BiChartVersion, BiDimensionVersion, BiMetricVersion } from '../../../entities/bi/visualizationTypes';
import * as biApi from '../../../shared/api/biApi';
import { ApiError } from '../../../shared/api/httpClient';
import { clearAuthSession, setAuthSession } from '../../../shared/api/authSessionStorage';
import { ChartEditor } from './ChartEditor';

const datasetVersion: BiDatasetVersion = {
  versionId: 'dataset-version', datasetId: 'dataset', revisionNo: 1, status: 'PUBLISHED',
  queryVersionId: 'query-version', outputSchemaSnapshot: '[]', maxRows: 100,
  queryTimeoutSeconds: 15, cacheTtlSeconds: 0, versionNo: '1'
};
const dimensionVersion: BiDimensionVersion = {
  versionId: 'dimension-version', dimensionId: 'dimension', datasetId: 'dataset',
  datasetVersionId: 'dataset-version', revisionNo: 1, status: 'PUBLISHED',
  sourceColumn: 'region', valueType: 'STRING', semanticType: 'CATEGORY', versionNo: '1'
};
const metricVersion: BiMetricVersion = {
  versionId: 'metric-version', metricId: 'metric', datasetId: 'dataset',
  datasetVersionId: 'dataset-version', revisionNo: 1, status: 'PUBLISHED',
  aggregation: 'SUM', resultType: 'DECIMAL', versionNo: '1'
};
const chartVersion: BiChartVersion = {
  versionId: 'chart-version', chartId: 'chart', datasetVersionId: 'dataset-version',
  revisionNo: 1, status: 'DRAFT', chartType: 'BAR',
  dimensions: [{ dimensionVersionId: 'dimension-version', role: 'CATEGORY', orderNo: 0 }],
  metrics: [{ metricVersionId: 'metric-version', role: 'VALUE', orderNo: 0 }],
  versionNo: '3'
};

function mockCatalog() {
  vi.spyOn(biApi, 'listDatasets').mockResolvedValue({
    items: [{ datasetId: 'dataset', code: 'sales', name: '销售', currentPublishedVersionId: 'dataset-version', enabled: true, versionNo: '1' }],
    pageNo: 1, pageSize: 50, total: 1, totalPages: 1, hasNext: false
  });
  vi.spyOn(biApi, 'listDimensions').mockResolvedValue({
    items: [{ dimensionId: 'dimension', datasetId: 'dataset', code: 'region', name: '地区', currentPublishedVersionId: 'dimension-version', enabled: true, versionNo: '1' }],
    pageNo: 1, pageSize: 50, total: 1, totalPages: 1, hasNext: false
  });
  vi.spyOn(biApi, 'listMetrics').mockResolvedValue({
    items: [{ metricId: 'metric', datasetId: 'dataset', code: 'amount', name: '金额', currentPublishedVersionId: 'metric-version', enabled: true, versionNo: '1' }],
    pageNo: 1, pageSize: 50, total: 1, totalPages: 1, hasNext: false
  });
  vi.spyOn(biApi, 'getDatasetVersion').mockResolvedValue(datasetVersion);
  vi.spyOn(biApi, 'getDimensionVersion').mockResolvedValue(dimensionVersion);
  vi.spyOn(biApi, 'getMetricVersion').mockResolvedValue(metricVersion);
  vi.spyOn(biApi, 'getChartVersion').mockResolvedValue(chartVersion);
  vi.spyOn(biApi, 'updateChartMetadata').mockResolvedValue(undefined);
  vi.spyOn(biApi, 'getChart').mockResolvedValue({ chartId: 'chart', code: 'sales_chart', name: '销售图表', enabled: false, versionNo: '3' });
}

describe('ChartEditor workspace', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); clearAuthSession(); });

  it.each(['KPI', 'TABLE'] as const)('creates a valid %s from a single metric', async type => {
    mockCatalog();
    const create = vi.spyOn(biApi, 'createChart').mockRejectedValue(new Error('stop after inspecting payload'));
    render(<ChartEditor embedded permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await selectChartOption('图表类型', type);
    await selectChartOption('Dataset', '销售 (sales)');
    await screen.findByText('已加载数据集版本 ID dataset-version');
    await selectChartOption('指标', '金额 (amount)');
    await screen.findByText('已加载指标版本 ID metric-version');
    const save = screen.getByRole('button', { name: '保存草稿' });
    fireEvent.click(save);
    await waitFor(() => expect(screen.getByLabelText('编码')).toHaveFocus());
    expect(create).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'SALES_' + type } });
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: '销售额' } });
    fireEvent.click(save);
    await waitFor(() => expect(create).toHaveBeenCalled());
    expect(create.mock.calls[0][0]).toMatchObject({
      code: 'SALES_' + type, name: '销售额',
      chartType: type, metrics: [{ metricVersionId: 'metric-version', role: type === 'KPI' ? 'VALUE' : 'TABLE_COLUMN' }],
      ...(type === 'KPI' && { style: { legend: false } })
    });
  });

  it('allows cancelling a conversion before mapping both dimensions and metrics to table columns', async () => {
    mockCatalog();
    const save = vi.spyOn(biApi, 'updateChartDraft').mockRejectedValue(new Error('stop after inspecting payload'));
    render(<ChartEditor embedded versionId="chart-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('销售图表');
    await selectChartOption('图表类型', 'TABLE');
    fireEvent.click(await screen.findByRole('button', { name: '保留原类型' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByRole('button', { name: '校验' })).toBeEnabled();
    await selectChartOption('图表类型', 'TABLE');
    fireEvent.click(await screen.findByRole('button', { name: '确认切换' }));
    await waitFor(() => expect(screen.getByRole('button', { name: '校验' })).toBeDisabled());
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(save).toHaveBeenCalledWith('chart-version', expect.objectContaining({
      chartType: 'TABLE', dimensions: [{ dimensionVersionId: 'dimension-version', role: 'TABLE_COLUMN' }], metrics: [{ metricVersionId: 'metric-version', role: 'TABLE_COLUMN' }]
    })));
  });

  it('preserves bindings and blocks writes during and after a failed replacement', async () => {
    mockCatalog();
    const save = vi.spyOn(biApi, 'updateChartDraft');
    vi.mocked(biApi.getChartVersion).mockResolvedValue({ ...chartVersion, chartType: 'TABLE',
      metrics: [...chartVersion.metrics, { metricVersionId: 'other', orderNo: 1, role: 'TABLE_COLUMN' }] });
    vi.mocked(biApi.listMetrics).mockResolvedValue({ items: [{
      metricId: 'new', datasetId: 'dataset', currentPublishedVersionId: 'new-version', code: 'new', name: '新指标', enabled: true, versionNo: '1'
    }], pageNo: 1, pageSize: 50, total: 1, totalPages: 1, hasNext: false });
    render(<ChartEditor embedded versionId="chart-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByText('已加载指标版本 ID metric-version');
    let fail!: (cause: Error) => void;
    vi.mocked(biApi.getMetricVersion).mockImplementationOnce(() => new Promise<never>((_resolve, reject) => { fail = reject; }));
    await selectChartOption('指标', '新指标 (new)');
    const submit = screen.getByRole('button', { name: '保存草稿' });
    expect(submit).toBeDisabled();
    await act(async () => fail(new Error('模拟 503')));
    expect(await screen.findByText(/模拟 503/)).toBeVisible();
    expect(screen.getByText('已加载指标版本 ID metric-version')).toBeVisible();
    expect(submit).toBeDisabled();
    fireEvent.click(submit);
    expect(save).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '保留原指标' }));
    expect(submit).toBeEnabled();
  });

  it('only applies the latest metric response and preserves the other ordered columns', async () => {
    mockCatalog();
    const save = vi.spyOn(biApi, 'updateChartDraft').mockRejectedValue(new Error('inspect payload'));
    vi.mocked(biApi.getChartVersion).mockResolvedValue({ ...chartVersion, chartType: 'TABLE',
      metrics: [...chartVersion.metrics, { metricVersionId: 'tail', orderNo: 1, role: 'TABLE_COLUMN' }] });
    vi.mocked(biApi.listMetrics).mockResolvedValue({ items: ['one', 'two'].map(code => ({
      metricId: code, datasetId: 'dataset', currentPublishedVersionId: code, code, name: code, enabled: true, versionNo: '1'
    })), pageNo: 1, pageSize: 50, total: 2, totalPages: 1, hasNext: false });
    render(<ChartEditor embedded versionId="chart-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByText('已加载指标版本 ID metric-version');
    let finish!: (value: BiMetricVersion) => void;
    vi.mocked(biApi.getMetricVersion).mockImplementationOnce(() => new Promise<BiMetricVersion>(resolve => { finish = resolve; }))
      .mockResolvedValueOnce({ ...metricVersion, versionId: 'two' });
    await selectChartOption('指标', 'one (one)');
    await selectChartOption('指标', 'two (two)');
    await screen.findByText('已加载指标版本 ID two');
    await act(async () => { finish({ ...metricVersion, versionId: 'one' }); });
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(save).toHaveBeenCalledWith('chart-version', expect.objectContaining({
      metrics: [{ metricVersionId: 'two', role: 'TABLE_COLUMN' }, { metricVersionId: 'tail', role: 'TABLE_COLUMN' }]
    })));
  });

  it('keeps the draft on publication conflict and requires a fresh explicit version selection', async () => {
    mockCatalog();
    const save = vi.spyOn(biApi, 'updateChartDraft').mockRejectedValueOnce(new ApiError('validation', 'changed', 409, 'BI_CHART_DEPENDENCY_CHANGED'))
      .mockRejectedValueOnce(new Error('stop at reviewed request'));
    render(<ChartEditor embedded versionId="chart-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByText('已加载指标版本 ID metric-version');
    await selectChartOption('图表类型', 'TABLE');
    fireEvent.click(await screen.findByRole('button', { name: '确认切换' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    vi.mocked(biApi.listMetrics).mockResolvedValue({ items: [{
      metricId: 'metric', datasetId: 'dataset', currentPublishedVersionId: 'new-version', code: 'amount', name: '更新的金额', enabled: true, versionNo: '2'
    }], pageNo: 1, pageSize: 50, total: 1, totalPages: 1, hasNext: false });
    const submit = screen.getByRole('button', { name: '保存草稿' });
    fireEvent.click(submit);
    await screen.findByText(/发布版本已变更/);
    expect(submit).toBeDisabled();
    expect(screen.getByText('已加载指标版本 ID metric-version')).toBeVisible();
    expect(biApi.updateChartMetadata).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '刷新可选版本' }));
    await waitFor(() => expect(biApi.listMetrics).toHaveBeenCalledTimes(2));
    vi.mocked(biApi.getMetricVersion).mockResolvedValue({ ...metricVersion, versionId: 'new-version' });
    await selectChartOption('指标', '更新的金额 (amount)');
    await screen.findByText('已加载指标版本 ID new-version');
    fireEvent.click(submit);
    await waitFor(() => expect(save).toHaveBeenLastCalledWith('chart-version', expect.objectContaining({
      chartType: 'TABLE', metrics: [{ metricVersionId: 'new-version', role: 'TABLE_COLUMN' }]
    })));
  });

  it('does not restore the old metric tail when a user explicitly clears then reselects for KPI', async () => {
    mockCatalog();
    vi.mocked(biApi.getChartVersion).mockResolvedValue({ ...chartVersion, chartType: 'TABLE', dimensions: [],
      metrics: [...chartVersion.metrics, { metricVersionId: 'other', orderNo: 1, role: 'TABLE_COLUMN' }] });
    const save = vi.spyOn(biApi, 'updateChartDraft').mockRejectedValue(new Error('stop'));
    render(<ChartEditor embedded versionId="chart-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByText('已加载指标版本 ID metric-version');
    await selectChartOption('图表类型', 'KPI');
    fireEvent.click(await screen.findByRole('button', { name: '确认切换' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    fireEvent.mouseDown(selectedChartText('指标')!.querySelector('.ant-select-clear')!);
    await selectChartOption('指标', '金额 (amount)');
    await screen.findByText('已加载指标版本 ID metric-version');
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(save).toHaveBeenCalled());
    expect(save.mock.calls[0][1].metrics).toEqual([{ metricVersionId: 'metric-version', role: 'VALUE' }]);
  });

  it.each([1, 16, 64])('saves %i ordered columns without resolving them one request at a time', async size => {
    mockCatalog();
    const metrics = Array.from({ length: size }, (_, orderNo) => ({
      metricVersionId: orderNo ? String(400 + orderNo) : 'metric-version', orderNo, role: 'TABLE_COLUMN' as const
    }));
    vi.mocked(biApi.getChartVersion).mockResolvedValue({ ...chartVersion, chartType: 'TABLE', dimensions: [], metrics });
    const save = vi.spyOn(biApi, 'updateChartDraft').mockRejectedValue(new Error('stop'));
    render(<ChartEditor embedded versionId="chart-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByText('已加载指标版本 ID metric-version');
    await selectChartOption('图表类型', 'BAR');
    fireEvent.click(await screen.findByRole('button', { name: '确认切换' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await selectChartOption('图表类型', 'TABLE');
    fireEvent.click(await screen.findByRole('button', { name: '确认切换' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    vi.mocked(biApi.getMetricVersion).mockClear();
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(save).toHaveBeenCalledOnce());
    expect(biApi.getMetricVersion).not.toHaveBeenCalled();
    expect(save.mock.calls[0][1].metrics.map(item => item.metricVersionId)).toEqual(metrics.map(item => item.metricVersionId));
  });

  it('requires validation of the current definition and clears a stale success when editing', async () => {
    mockCatalog();
    render(<ChartEditor embedded versionId="chart-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('销售图表');
    await waitFor(() => expect(screen.getByRole('button', { name: '校验' })).toBeEnabled());
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    const validation = { valid: true, contentDigest: 'digest', issues: [], validatedAt: '2026-11-14T02:00:00Z' };
    vi.spyOn(biApi, 'validateChartVersion').mockResolvedValue(validation);
    vi.mocked(biApi.getChartVersion).mockResolvedValue({ ...chartVersion, validation, versionNo: '4' });
    fireEvent.click(screen.getByRole('button', { name: '校验' }));
    await screen.findByText('校验通过');
    expect(screen.getByRole('button', { name: '发布' })).toBeEnabled();
    await selectChartOption('图表类型', 'LINE');
    expect(screen.queryByText('校验通过')).not.toBeInTheDocument();
    expect(screen.getByText(/已修改，需重新校验/)).toBeVisible();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
  });

  it('searches the authorized dataset catalog beyond the first page', async () => {
    mockCatalog();
    vi.mocked(biApi.listDatasets).mockImplementation(async query => ({
      items: query.keyword ? [{ datasetId: 'dataset', code: 'late', name: '第二页目标', currentPublishedVersionId: 'dataset-version', enabled: true, versionNo: '1' }] : [],
      pageNo: query.pageNo, pageSize: 50, total: query.keyword ? 1 : 51, totalPages: query.keyword ? 1 : 2, hasNext: !query.keyword
    }));
    render(<ChartEditor embedded permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    const user = userEvent.setup();
    await user.type(screen.getByRole('combobox', { name: 'Dataset' }), '第二页目标');
    expect(await screen.findByText('第二页目标 (late)', { selector: '.ant-select-item-option-content' })).toBeVisible();
    expect(biApi.listDatasets).toHaveBeenLastCalledWith(expect.objectContaining({ keyword: '第二页目标', pageNo: 1, versionStatus: 'PUBLISHED' }));
  });

  it.each(['success', 'failure'] as const)('discards child binding %s after switching Dataset A to B', async (outcome) => {
    mockCatalog();
    vi.mocked(biApi.listDatasets).mockResolvedValue({ items: [
      { datasetId: 'dataset', code: 'a', name: 'A', currentPublishedVersionId: 'dataset-version', enabled: true, versionNo: '1' },
      { datasetId: 'b', code: 'b', name: 'B', currentPublishedVersionId: 'b-version', enabled: true, versionNo: '1' }
    ], pageNo: 1, pageSize: 50, total: 2, totalPages: 1, hasNext: false });
    vi.mocked(biApi.getDatasetVersion).mockImplementation(async id => id === 'b-version' ? { ...datasetVersion, datasetId: 'b', versionId: id } : datasetVersion);
    let finishDimension!: (value: BiDimensionVersion) => void;
    let rejectDimension!: (error: Error) => void;
    let finishMetric!: (value: BiMetricVersion) => void;
    let rejectMetric!: (error: Error) => void;
    vi.mocked(biApi.getDimensionVersion).mockImplementation(() => new Promise<BiDimensionVersion>((resolve, reject) => { finishDimension = resolve; rejectDimension = reject; }));
    vi.mocked(biApi.getMetricVersion).mockImplementation(() => new Promise<BiMetricVersion>((resolve, reject) => { finishMetric = resolve; rejectMetric = reject; }));
    render(<ChartEditor embedded permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await selectChartOption('Dataset', 'A (a)');
    await screen.findByText('已加载数据集版本 ID dataset-version');
    await selectChartOption('维度', '地区 (region)');
    await selectChartOption('指标', '金额 (amount)');
    await selectChartOption('Dataset', 'B (b)');
    await screen.findByText('已加载数据集版本 ID b-version');
    await act(async () => {
      if (outcome === 'success') { finishDimension(dimensionVersion); finishMetric(metricVersion); }
      else { rejectDimension(new Error('旧维度失败')); rejectMetric(new Error('旧指标失败')); }
    });
    expect(screen.queryByText('已加载维度版本 ID dimension-version')).not.toBeInTheDocument();
    expect(screen.queryByText('已加载指标版本 ID metric-version')).not.toBeInTheDocument();
    expect(screen.queryByText('旧维度失败')).not.toBeInTheDocument();
    expect(screen.queryByText('旧指标失败')).not.toBeInTheDocument();
  });

  it('invalidates the old semantic catalog as soon as the parent changes, before B loads', async () => {
    mockCatalog();
    vi.mocked(biApi.listDatasets).mockResolvedValue({ items: [
      { datasetId: 'dataset', code: 'a', name: 'A', currentPublishedVersionId: 'dataset-version', enabled: true, versionNo: '1' },
      { datasetId: 'b', code: 'b', name: 'B', currentPublishedVersionId: 'b-version', enabled: true, versionNo: '1' }
    ], pageNo: 1, pageSize: 50, total: 2, totalPages: 1, hasNext: false });
    let finishCatalog!: (value: Awaited<ReturnType<typeof biApi.listDimensions>>) => void;
    vi.mocked(biApi.listDimensions).mockImplementationOnce(() => new Promise<Awaited<ReturnType<typeof biApi.listDimensions>>>(resolve => { finishCatalog = resolve; }));
    let finishB!: (value: BiDatasetVersion) => void;
    vi.mocked(biApi.getDatasetVersion).mockResolvedValueOnce(datasetVersion).mockImplementationOnce(() => new Promise<BiDatasetVersion>(resolve => { finishB = resolve; }));
    render(<ChartEditor embedded permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await selectChartOption('Dataset', 'A (a)');
    await waitFor(() => expect(biApi.listDimensions).toHaveBeenCalledOnce());
    await selectChartOption('Dataset', 'B (b)');
    await act(async () => finishCatalog({ items: [{ dimensionId: 'dimension', datasetId: 'dataset', code: 'region', name: '过期目录', currentPublishedVersionId: 'dimension-version', enabled: true, versionNo: '1' }], pageNo: 1, pageSize: 50, total: 1, totalPages: 1, hasNext: false }));
    expect(screen.queryByRole('option', { name: '过期目录 (region)' })).not.toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '维度' })).toBeDisabled();
    await act(async () => finishB({ ...datasetVersion, datasetId: 'b', versionId: 'b-version' }));
  });

  it('retains failed Chart writes and serializes save and publish using the domain version', async () => {
    mockCatalog();
    const update = vi.spyOn(biApi, 'updateChartDraft').mockRejectedValueOnce(new Error('保存失败：连接中断'));
    let rejectPublish!: (error: Error) => void;
    const publish = vi.spyOn(biApi, 'publishChartVersion').mockImplementation(() => new Promise<BiChartVersion>((_, reject) => { rejectPublish = reject; }));
    render(<ChartEditor embedded versionId="chart-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('销售图表');
    await waitFor(() => expect(selectedChartText('指标')).toHaveTextContent('金额 (amount)'));
    await selectChartOption('图表类型', 'LINE');
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: '保留新名称' } });
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('保存失败');
    expect(screen.getByLabelText('名称')).toHaveValue('保留新名称');
    expect(update).toHaveBeenCalledWith('chart-version', expect.objectContaining({ expectedVersionNo: '3' }));
    const button = screen.getByRole('button', { name: '发布' });
    expect(button).toBeDisabled();
    fireEvent.click(button);
    expect(publish).not.toHaveBeenCalled();
    update.mockResolvedValueOnce({ ...chartVersion, versionNo: '4', validation: { valid: true, contentDigest: 'digest', issues: [], validatedAt: '2026-11-14T02:00:00Z' } });
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(button).toBeEnabled());
    act(() => { fireEvent.click(button); fireEvent.click(button); fireEvent.click(screen.getByRole('button', { name: '保存草稿' })); });
    await waitFor(() => expect(publish).toHaveBeenCalledOnce());
    expect(update).toHaveBeenCalledTimes(2);
    expect(screen.getByLabelText('名称')).toBeDisabled();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
    expect(publish).toHaveBeenCalledWith('chart-version', { expectedVersionNo: '4', expectedChartVersionNo: '4' });
    await act(async () => rejectPublish(new Error('发布失败：版本冲突')));
    expect(screen.getByRole('alert')).toHaveTextContent('发布失败');
    expect(screen.getByLabelText('名称')).toHaveValue('保留新名称');
  });

  it('shows data bindings, display fields and validation together without saving', async () => {
    mockCatalog();
    const update = vi.spyOn(biApi, 'updateChartDraft');
    const user = userEvent.setup();
    render(<ChartEditor embedded versionId="chart-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);

    expect(await screen.findByDisplayValue('销售图表')).toBeInTheDocument();
    await waitFor(() => expect(selectedChartText('维度')).toHaveTextContent('地区 (region)'));
    expect(selectedChartText('指标')).toHaveTextContent('金额 (amount)');
    await user.clear(screen.getByLabelText('名称'));
    await user.type(screen.getByLabelText('名称'), '新图表名');
    expect(selectedChartText('维度')).toHaveTextContent('地区 (region)');
    expect(screen.getByRole('combobox', { name: '维度' })).toBeVisible();
    expect(selectedChartText('指标')).toHaveTextContent('金额 (amount)');
    expect(screen.getByLabelText('名称')).toHaveValue('新图表名');
    expect(update).not.toHaveBeenCalled();
  });

  it('previews actual dataset rows and forwards their execution timestamp', async () => {
    mockCatalog();
    vi.mocked(biApi.getChartVersion).mockResolvedValue({ ...chartVersion, versionId: '501', datasetVersionId: '201', chartType: 'TABLE' });
    vi.mocked(biApi.getDatasetVersion).mockResolvedValue({ ...datasetVersion, versionId: '201' });
    const result = { columns: ['region'], rows: [{ values: { region: { type: 'STRING' as const, value: 'EU' } } }], refreshedAt: '2026-10-01T00:00:00Z' };
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'test-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const request = vi.fn(async (url: string, init?: RequestInit) => {
      if (url === '/api/v1/bi/published-dataset-versions/201/preview' && init?.method === 'POST') {
        return { ok: true, status: 200, json: async () => ({ success: true, data: result }) };
      }
      return { ok: false, status: 404, json: async () => ({ success: false, code: 'BI_RESOURCE_NOT_FOUND', message: 'Dataset draft not found' }) };
    });
    vi.stubGlobal('fetch', request);
    type PreviewResult = Awaited<ReturnType<typeof biApi.previewChartVersion>>;
    let finish!: (result: PreviewResult) => void;
    const preview = vi.spyOn(biApi, 'previewChartVersion').mockImplementationOnce(() => new Promise<PreviewResult>(resolve => { finish = resolve; }));
    const user = userEvent.setup();
    render(<ChartEditor embedded versionId="501" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('销售图表');
    await user.click(screen.getByRole('button', { name: '预览' }));
    await waitFor(() => expect(preview).toHaveBeenCalledWith('501', { expectedVersionNo: '3', filters: [], result }));
    expect(screen.getByLabelText('名称')).toBeDisabled();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '预览' })).toBeDisabled();
    await act(async () => finish({ columns: [], categories: [], series: [], rows: [], metrics: {} }));
    expect(screen.getByText('预览成功，数据 1 行')).toBeVisible();
    expect(screen.getByRole('heading', { name: '预览结果' })).toHaveFocus();
    expect(screen.getByLabelText('名称')).toBeEnabled();
    expect(request).toHaveBeenCalledWith('/api/v1/bi/published-dataset-versions/201/preview', expect.objectContaining({ method: 'POST', body: '{"viewerFilterValues":{}}' }));
  });

  it('shows incompatible bindings alongside the fields and blocks publish', async () => {
    mockCatalog();
    render(<ChartEditor embedded versionId="chart-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('销售图表');
    await selectChartOption('图表类型', 'KPI');
    fireEvent.click(await screen.findByRole('button', { name: '确认切换' }));
    expect(await screen.findByText(/KPI 只能绑定一个指标且不能绑定维度/)).toBeInTheDocument();
    expect(screen.queryByText('可以发布')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
  });
});

async function selectChartOption(label: string, option: string) {
  const user = userEvent.setup();
  await user.click(screen.getByRole('combobox', { name: label }));
  await user.click(await screen.findByText(option, { selector: '.ant-select-item-option-content' }));
}

function selectedChartText(label: string) {
  return screen.getByRole('combobox', { name: label }).closest('.ant-select');
}
