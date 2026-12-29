import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportCanvasEvent, ReportCanvasSelection } from '../../../entities/reporting/canvasTypes';
import type { ReportDefinitionPayload, ReportDefinitionSummary, ReportVersionDetail } from '../../../entities/reporting/definitionTypes';
import type { ReportPreviewResult } from '../../../entities/reporting/executionTypes';
import type { ReportRendererCatalogItem } from '../../../entities/reporting/rendererTypes';
import { ApiError } from '../../../shared/api/httpClient';
import { reportingApi } from '../../../shared/api/reportingApi';
import type { ReportVersionSummary } from '../../../shared/api/reportingApi';
import type { SpreadsheetCanvasAdapter } from '../spreadsheet-canvas/SpreadsheetCanvasAdapter';
import * as parts from './reportWorkspaceModules';
import * as resourceModel from './resources/reportResourceModel';
import { ReportDesigner } from './ReportDesigner';

describe('ReportDesigner', () => {
  it('locates blank cells, keeps the same canvas in focus mode and saves once from the keyboard', async () => {
    const adapter = fakeAdapter();
    const initial = draftVersion();
    initial.definition.workbook.sheets[0].cells = [];
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(initial);
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    const save = vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_id, request) => draftVersion({ definition: request.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await waitFor(() => expect(screen.getByLabelText('单元格地址')).toHaveValue('A1'));
    const address = screen.getByLabelText('单元格地址');
    fireEvent.click(screen.getByRole('button', { name: '专注模式' }));
    expect(screen.queryByRole('complementary', { name: '属性' })).toBeNull();
    fireEvent.focus(address);
    fireEvent.change(address, { target: { value: 'c7' } });
    fireEvent.keyDown(address, { key: 'Enter', keyCode: 13 });
    expect(adapter.execute).toHaveBeenCalledWith(expect.objectContaining({
      type: 'SELECT', selection: expect.objectContaining({ range: {
        startRowIndex: 6, startColumnIndex: 2, endRowIndex: 6, endColumnIndex: 2
      } })
    }));
    const formula = screen.getByLabelText('公式');
    expect(formula).toHaveFocus();
    fireEvent.keyDown(formula, { key: 'g', metaKey: true });
    expect(address).toHaveFocus();
    fireEvent.change(formula, { target: { value: '=1' } });
    expect(screen.getByRole('button', { name: '预览' })).toBeDisabled();
    fireEvent.keyDown(formula, { key: 'Enter', keyCode: 13 });
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(screen.getByRole('complementary', { name: '属性' })).toBeVisible();
    fireEvent.keyDown(window, { key: 's', metaKey: true });
    fireEvent.keyDown(window, { key: 's', ctrlKey: true });
    await waitFor(() => expect(save).toHaveBeenCalledOnce());
    expect(save.mock.calls[0][1].definition.workbook.sheets[0].cells).toContainEqual(expect.objectContaining({
      position: expect.objectContaining({ rowIndex: 6, columnIndex: 2 })
    }));
    expect(adapter.mount).toHaveBeenCalledOnce();
  });

  it('locates a referencing formula on another sheet without deleting or dirtying the draft', async () => {
    const adapter = fakeAdapter();
    const definition = draftDefinitionWithTwoSheets();
    definition.parameters = [{ parameterKey: 'channel', valueType: 'TEXT', required: false }];
    const target = definition.workbook.sheets[1].cells[0];
    Object.assign(target, { kind: 'FORMULA', literal: null, expression: { type: 'PARAM_REF', parameterKey: 'channel' } });
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({ definition }));
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    fireEvent.click(await screen.findByRole('button', { name: '删除参数 channel' }));
    expect(await screen.findByText('“明细”中的 A1 引用了参数 channel')).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: '定位单元格 detail_title' }));
    expect(adapter.execute).toHaveBeenCalledWith(expect.objectContaining({
      type: 'SELECT', selection: expect.objectContaining({ sheetKey: 'detail', activeCellKey: 'detail_title' })
    }));
    expect(screen.getByLabelText('单元格地址')).toHaveFocus();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
  });

  it('reviews the workbook inventory and jumps straight to the chosen sheet', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({ definition: draftDefinitionWithTwoSheets() }));
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    render(<ReportDesigner reportId="101" adapter={adapter} />);
    fireEvent.click(await screen.findByRole('button', { name: '检查发布条件' }));
    const review = within(screen.getByRole('region', { name: '发布条件检查' }));
    expect(review.getByText('2 张工作表')).toBeVisible();
    expect(review.getByText('Asia/Shanghai')).toBeVisible();
    fireEvent.click(review.getByRole('button', { name: '查看工作表 明细' }));
    expect(screen.queryByRole('region', { name: '发布条件检查' })).toBeNull();
    expect(adapter.execute).toHaveBeenCalledWith(expect.objectContaining({
      type: 'SELECT', selection: expect.objectContaining({ sheetKey: 'detail' })
    }));
    expect(adapter.mount).toHaveBeenCalledOnce();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
  });

  it('retains a rejected formula until corrected or cancelled and discards temporary reference cells', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    const save = vi.spyOn(reportingApi, 'saveDraft');
    render(<ReportDesigner reportId="101" adapter={adapter} />);
    await waitFor(() => expect(screen.getByLabelText('公式')).toBeEnabled());
    const formula = screen.getByLabelText('公式');
    fireEvent.change(formula, { target: { value: '=1+' } });
    fireEvent.keyDown(formula, { key: 'Enter', keyCode: 13 });
    expect(formula).toHaveValue('=1+');
    expect(screen.getByRole('button', { name: '校验' })).toBeDisabled();
    fireEvent.change(formula, { target: { value: '=' } });
    act(() => adapter.emit({ type: 'SELECTION_CHANGED', selection: {
      sheetKey: 'summary', range: { startRowIndex: 12, startColumnIndex: 1, endRowIndex: 12, endColumnIndex: 1 }
    } }));
    await waitFor(() => expect(formula).toHaveValue('=B13'));
    fireEvent.keyDown(formula, { key: 'Escape' });
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '校验' })).toBeEnabled();
    expect(save).not.toHaveBeenCalled();
  });

  it('waits for the authorized draft before loading the canvas and retries a failed read in place', async () => {
    const adapter = Object.assign(fakeAdapter(), { freezeFirstRow: vi.fn(), getDebugCanvasState: vi.fn() });
    const get = vi.spyOn(reportingApi, 'getDraft').mockRejectedValueOnce(new ApiError('server', 'busy', 503)).mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    let finish!: (value: typeof adapter) => void;
    const start = vi.spyOn(parts, 'createReportCanvas').mockImplementation(() => new Promise<typeof adapter>(resolve => { finish = resolve; }));
    render(<ReportDesigner reportId="101" />);
    const retry = await screen.findByRole('button', { name: '重试读取报表设计' });
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('报表设计加载失败');
    expect(start).not.toHaveBeenCalled();
    fireEvent.click(retry);
    await screen.findByText('正在加载工作簿画布…');
    expect(get).toHaveBeenCalledTimes(2);
    expect(start).toHaveBeenCalledOnce();
    fireEvent.click(screen.getByRole('button', { name: '检查发布条件' }));
    await act(async () => { finish(adapter); });
    expect(adapter.mount).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '设计画布' }));
    await waitFor(() => expect(start).toHaveBeenCalledTimes(2));
    await act(async () => { finish(adapter); });
    expect(adapter.mount).toHaveBeenCalledOnce();
    fireEvent.click(screen.getByRole('button', { name: '检查发布条件' }));
    fireEvent.click(screen.getByRole('button', { name: '设计画布' }));
    expect(adapter.mount).toHaveBeenCalledOnce();
    expect(adapter.dispose).not.toHaveBeenCalled();
  });

  it('never loads Univer for a forbidden design', async () => {
    vi.spyOn(reportingApi, 'getDraft').mockRejectedValue(new ApiError('permission', 'forbidden', 403));
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    const start = vi.spyOn(parts, 'createReportCanvas');
    const back = vi.fn();
    render(<ReportDesigner reportId="101" onBack={back} />);
    await screen.findByText('无权查看当前报表设计。');
    expect(screen.getByRole('heading', { level: 1 })).toBeVisible();
    expect(start).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: '重试读取报表设计' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '返回报表列表' }));
    expect(back).toHaveBeenCalledOnce();
  });

  it('does not load Univer without a sheet and preserves the first unsaved sheet across a failed load and retry', async () => {
    const get = vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(emptyLifecycleDraftVersion());
    const save = vi.spyOn(reportingApi, 'saveDraft');
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    const adapter = Object.assign(fakeAdapter(), { freezeFirstRow: vi.fn(), getDebugCanvasState: vi.fn() });
    const load = vi.spyOn(parts, 'createReportCanvas').mockRejectedValueOnce(new Error('network')).mockResolvedValueOnce(adapter);
    render(<ReportDesigner reportId="101" />);
    expect(await screen.findByText('暂无工作表')).toBeVisible();
    expect(load).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '新增工作表' }));
    expect(await screen.findByText('工作簿画布加载失败')).toBeVisible();
    expect(screen.getByText('草稿未保存')).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: '重试加载工作簿画布' }));
    await waitFor(() => expect(adapter.mount).toHaveBeenCalledOnce());
    expect(adapter.mount).toHaveBeenCalledWith(expect.any(HTMLElement), expect.objectContaining({ sheets: [expect.objectContaining({ sheetKey: expect.any(String) })] }));
    expect(get).toHaveBeenCalledOnce();
    expect(save).not.toHaveBeenCalled();
    expect(screen.getByText('草稿未保存')).toBeVisible();
  });

  it('keeps injected canvases independent and retries the preview renderer without executing the preview twice', async () => {
    const adapter = fakeAdapter();
    const canvas = vi.spyOn(parts, 'createReportCanvas');
    const renderer = vi.spyOn(parts, 'loadReportPreview').mockRejectedValueOnce(new Error('network'));
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    const preview = vi.spyOn(reportingApi, 'preview').mockResolvedValue({ cellValues: {}, slotResults: {}, regionResults: {}, diagnostics: [], dependencies: [], datasetExecutionStamps: {} });
    render(<ReportDesigner reportId="101" adapter={adapter} />);
    await screen.findByText('月度销售报表');
    expect(canvas).not.toHaveBeenCalled();
    expect(renderer).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '预览' }));
    fireEvent.click(await screen.findByRole('button', { name: '重试加载预览视图' }));
    expect(await screen.findByText('临时预览')).toBeVisible();
    expect(screen.getByText('版本 7（ID 201）')).toBeVisible();
    expect(preview).toHaveBeenCalledOnce();
    expect(renderer).toHaveBeenCalledTimes(2);
    fireEvent.click(screen.getByRole('button', { name: '返回设计' }));
    expect(adapter.mount).toHaveBeenCalledOnce();
    expect(adapter.dispose).not.toHaveBeenCalled();
  });

  it('shares resource checks across panels and only rescans the workbook after a semantic change', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    const diagnostics = vi.spyOn(resourceModel, 'reportResourceDiagnostics');
    render(<ReportDesigner reportId="101" adapter={adapter} />);
    await screen.findByText('月度销售报表');
    await waitFor(() => expect(diagnostics).toHaveBeenCalled());
    diagnostics.mockClear();
    act(() => adapter.emit({ type: 'SELECTION_CHANGED', selection: {
      sheetKey: 'summary', activeCellKey: 'profit',
      range: { startRowIndex: 3, endRowIndex: 3, startColumnIndex: 3, endColumnIndex: 3 }
    } }));
    expect(diagnostics).not.toHaveBeenCalled();
    act(() => adapter.emit({ type: 'COMMAND_APPLIED', command: {
      type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 3, columnIndex: 3 },
      value: { type: 'NUMBER', value: 12 }
    } }));
    expect(diagnostics).toHaveBeenCalledOnce();
  });

  it('keeps read-only draft viewing free of writes, preview execution and publish', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    const save = vi.spyOn(reportingApi, 'saveDraft');
    const preview = vi.spyOn(reportingApi, 'preview');
    render(<ReportDesigner reportId="101" adapter={adapter} canWrite={false} canPublish={false} />);
    await screen.findByText('月度销售报表');
    expect(adapter.setReadOnly).toHaveBeenLastCalledWith(true);
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '预览' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    act(() => adapter.emit({ type: 'COMMAND_APPLIED', command: { type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 0, columnIndex: 0 }, value: { type: 'TEXT', value: '不能写入' } } }));
    expect(save).not.toHaveBeenCalled();
    expect(preview).not.toHaveBeenCalled();
  });

  it('checks a binding outside the first catalog page by exact version', async () => {
    const draft = emptyLifecycleDraftVersion();
    draft.definition.datasets = [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }];
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draft);
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue({ ...page([]), total: 101, totalPages: 2, hasNext: true });
    const lookup = vi.spyOn(reportingApi, 'getCatalogDataset').mockResolvedValue(catalogDataset());
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} />);
    await screen.findByText('月度销售报表');
    await waitFor(() => expect(lookup).toHaveBeenCalledWith('101'));
    await waitFor(() => expect(screen.getByRole('button', { name: '删除数据集 sales' })).toBeEnabled());
    expect(reportingApi.listCatalogDatasets).toHaveBeenCalledTimes(1);
  });

  it('only allows a persisted historical reference to be reviewed and migrated or removed', async () => {
    const draft = emptyLifecycleDraftVersion({ validation: successfulValidation() });
    draft.definition.datasets = [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }];
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draft);
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([{ ...catalogDataset(), datasetVersionId: '102', revisionNo: 4 }]));
    vi.spyOn(reportingApi, 'getCatalogDataset').mockRejectedValue(new ApiError('server', 'unavailable', 409, 'BI_DEPENDENCY_UNAVAILABLE'));
    const lookup = vi.spyOn(reportingApi, 'getBoundCatalogDataset').mockResolvedValue({ ...catalogDataset(), boundOnly: true });
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} />);
    await screen.findByText('月度销售报表');
    await waitFor(() => expect(lookup).toHaveBeenCalledWith('101', draft.id, '101'));
    await waitFor(() => expect(screen.getByRole('button', { name: '删除数据集 sales' })).toBeEnabled());
    expect(screen.getByText('历史版本 · 只读')).toBeVisible();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
  });

  it('keeps a revoked older version locked even when a newer version is in the authorized catalog', async () => {
    const draft = emptyLifecycleDraftVersion({ validation: successfulValidation() });
    draft.definition.datasets = [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }];
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draft);
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([{ ...catalogDataset(), datasetVersionId: '102', revisionNo: 4 }]));
    const bound = vi.spyOn(reportingApi, 'getBoundCatalogDataset');
    let deny!: (reason: Error) => void;
    const lookup = vi.spyOn(reportingApi, 'getCatalogDataset').mockImplementation(() => new Promise<never>((_resolve, reject) => { deny = reject; }));
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} />);
    await screen.findByText('正在核对已绑定的数据集版本…');
    await waitFor(() => expect(lookup).toHaveBeenCalledWith('101'));
    expect(screen.queryByText(/固定版本目录元数据不可用/)).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    await act(async () => deny(new ApiError('permission', 'denied', 403)));
    expect(await screen.findByText(/无权查看此版本/)).toBeVisible();
    expect(bound).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '删除数据集 sales' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    expect(screen.queryByText('销售')).not.toBeInTheDocument();
  });

  it('requires publish permission even for a valid clean draft', async () => {
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(emptyLifecycleDraftVersion({ validation: successfulValidation() }));
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} canWrite canPublish={false} />);
    await screen.findByText('月度销售报表');
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '校验' })).toBeEnabled();
  });

  afterEach(() => {
    cleanup();
    vi.useRealTimers();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('keeps canvas edits and the selected worksheet when switching small-screen panels', async () => {
    mockSinglePanelLayout();
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    const onBack = vi.fn();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({ definition: draftDefinitionWithTwoSheets() }));
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    const save = vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} onBack={onBack} />);

    const switcher = await screen.findByRole('radiogroup', { name: '报表工作区' });
    const canvas = screen.getByTestId('report-spreadsheet-canvas');
    expect(within(switcher).getByRole('radio', { name: '画布' })).toBeChecked();
    expect(canvas).toBeVisible();
    expect(screen.queryByRole('button', { name: '新增参数' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '添加区域' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '明细' }));
    act(() => adapter.emit({ type: 'COMMAND_APPLIED', command: {
      type: 'SET_CELL_VALUE', sheetKey: 'detail', position: { rowIndex: 0, columnIndex: 0 }, value: { type: 'TEXT', value: '修改明细' }
    } }));
    const canvasOption = within(switcher).getByRole('radio', { name: '画布' });
    act(() => canvasOption.focus());
    fireEvent.keyDown(canvasOption, { key: 'ArrowRight' });
    expect(within(switcher).getByRole('radio', { name: '属性' })).toBeChecked();
    expect(canvasOption).toHaveFocus();
    expect(screen.getByRole('button', { name: '添加区域' })).toBeVisible();
    expect(screen.getByText('detail_title')).toBeVisible();
    expect(canvas).not.toBeVisible();
    await user.click(within(switcher).getByText('资源'));
    expect(screen.getByRole('button', { name: '新增参数' })).toBeVisible();
    await user.click(within(switcher).getByText('画布'));

    expect(screen.getByTestId('report-spreadsheet-canvas')).toBe(canvas);
    expect(canvas).toBeVisible();
    expect(screen.getByRole('button', { name: '明细' })).toHaveAttribute('aria-current', 'true');
    expect(adapter.mount).toHaveBeenCalledTimes(1);
    expect(adapter.dispose).not.toHaveBeenCalled();
    expect(save).not.toHaveBeenCalled();

    await user.click(screen.getByRole('button', { name: '返回' }));
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(onBack).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(save).toHaveBeenCalledTimes(1));
    expect(findCell(save.mock.calls[0][1].definition, 'detail_title')?.literal).toEqual({ type: 'TEXT', value: '修改明细' });
  });

  it('reveals preview from the properties panel and restores the same design canvas on return', async () => {
    mockSinglePanelLayout();
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({ definition: draftDefinitionWithTwoSheets() }));
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    vi.spyOn(reportingApi, 'preview').mockResolvedValue({ cellValues: {}, slotResults: {}, regionResults: {}, diagnostics: [], dependencies: [], datasetExecutionStamps: {} });
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    const switcher = await screen.findByRole('radiogroup', { name: '报表工作区' });
    const canvas = screen.getByTestId('report-spreadsheet-canvas');
    await user.click(screen.getByRole('button', { name: '明细' }));
    await user.click(within(switcher).getByText('属性'));
    await user.click(screen.getByRole('button', { name: '预览' }));

    expect(await screen.findByRole('button', { name: '返回设计' })).toBeVisible();
    expect(within(switcher).getByRole('radio', { name: '画布' })).toBeChecked();
    expect(canvas).not.toBeVisible();
    await user.click(within(switcher).getByText('属性'));
    expect(screen.getByRole('button', { name: '添加区域' })).toBeVisible();
    await user.click(within(switcher).getByText('画布'));
    await user.click(screen.getByRole('button', { name: '返回设计' }));

    expect(screen.getByTestId('report-spreadsheet-canvas')).toBe(canvas);
    expect(canvas).toBeVisible();
    expect(screen.getByRole('button', { name: '明细' })).toHaveAttribute('aria-current', 'true');
    expect(screen.getByRole('button', { name: '设计画布' })).toHaveFocus();
    expect(adapter.mount).toHaveBeenCalledTimes(1);
    expect(adapter.dispose).not.toHaveBeenCalled();
  });

  it('reveals and focuses a missing preview parameter on a small screen', async () => {
    mockSinglePanelLayout();
    const definition = { ...draftDefinitionWithTwoSheets(), parameters: [{ parameterKey: 'region', valueType: 'TEXT' as const, required: true }] };
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({ definition }));
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    const preview = vi.spyOn(reportingApi, 'preview');
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} />);

    const switcher = await screen.findByRole('radiogroup', { name: '报表工作区' });
    expect(within(switcher).getByRole('radio', { name: '画布' })).toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: '预览' }));
    expect(within(switcher).getByRole('radio', { name: '属性' })).toBeChecked();
    expect(screen.getByText('请输入 region')).toBeVisible();
    expect(screen.getByRole('textbox', { name: 'region' })).toHaveFocus();
    expect(preview).not.toHaveBeenCalled();
  });

  it('keeps a resource drawer and canvas mounted as the viewport crosses the small-screen breakpoint', async () => {
    const setSinglePanelLayout = mockSinglePanelLayout(false);
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    const addParameter = await screen.findByRole('button', { name: '新增参数' });
    const canvas = screen.getByTestId('report-spreadsheet-canvas');
    expect(screen.queryByRole('radiogroup', { name: '报表工作区' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '添加区域' })).toBeVisible();
    await user.click(addParameter);
    const key = await screen.findByRole('textbox', { name: '参数键' });
    await user.type(key, 'new_parameter');
    act(() => setSinglePanelLayout(true));

    expect(key).toBeVisible();
    expect(key).toHaveValue('new_parameter');
    expect(screen.getByRole('button', { name: '校验' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '保存参数' }));
    await waitFor(() => expect(key).not.toBeInTheDocument());
    const switcher = screen.getByRole('radiogroup', { name: '报表工作区' });
    expect(within(switcher).getByRole('radio', { name: '资源' })).toBeChecked();
    expect(screen.getByRole('button', { name: '编辑参数 new_parameter' })).toBeVisible();
    expect(canvas).not.toBeVisible();
    act(() => setSinglePanelLayout(false));

    expect(screen.queryByRole('radiogroup', { name: '报表工作区' })).not.toBeInTheDocument();
    expect(screen.getByTestId('report-spreadsheet-canvas')).toBe(canvas);
    expect(canvas).toBeVisible();
    expect(screen.getByRole('button', { name: '添加区域' })).toBeVisible();
    expect(adapter.mount).toHaveBeenCalledTimes(1);
    expect(adapter.dispose).not.toHaveBeenCalled();
  });

  it('guards navigation and serialization while renderer JSON has unapplied edits', async () => {
    const onBack = vi.fn();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), definition: {
      ...draftDefinitionWithRevenueAndProfit(), presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v1', rendererConfig: {} }
    } });
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([{ rendererKey: 'operation_summary', contractVersion: 'v1', displayName: '经营日报', requiredSlots: [], optionalSlots: [], capabilities: ['SCREEN'], configSchema: {}, defaultConfig: {} }]);
    const save = vi.spyOn(reportingApi, 'saveDraft');
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} onBack={onBack} />);
    fireEvent.click(await screen.findByRole('button', { name: /新增 Renderer 配置/ }));
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '校验' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '预览' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '返回' }));
    fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(onBack).not.toHaveBeenCalled();
    const event = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(true);
    expect(save).not.toHaveBeenCalled();
    expect(screen.getByLabelText('Renderer 配置键 1')).toHaveValue('');
  });

  it('guides draft review without saving on navigation and exposes readable lifecycle actions', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    const saveDraft = vi.spyOn(reportingApi, 'saveDraft');
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '校验' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '预览' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '检查发布条件' }));
    expect(screen.getByText('请先校验当前草稿')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '设计画布' }));
    expect(screen.getByLabelText('公式')).toBeInTheDocument();
    expect(saveDraft).not.toHaveBeenCalled();
  });

  it.each(['预览', '校验'])('saves unsaved changes before %s and uses the saved version', async (actionName) => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({ definition: { ...draftDefinitionWithRevenueAndProfit(), parameters: [] } }));
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);
    const order: string[] = [];
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_id, command) => {
      order.push('save');
      return emptyLifecycleDraftVersion({ definition: command.definition, versionNo: '8' });
    });
    vi.spyOn(reportingApi, 'preview').mockImplementation(async () => { order.push('preview'); return { cellValues: {}, slotResults: {}, regionResults: {}, diagnostics: [], dependencies: [], datasetExecutionStamps: {} }; });
    vi.spyOn(reportingApi, 'validate').mockImplementation(async () => { order.push('validate'); return emptyLifecycleDraftVersion({ versionNo: '9', validation: successfulValidation() }); });
    render(<ReportDesigner reportId="101" adapter={adapter} />);
    await screen.findByText('月度销售报表');
    act(() => adapter.emit({ type: 'COMMAND_APPLIED', command: { type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 0, columnIndex: 0 }, value: { type: 'TEXT', value: '当前编辑' } } }));
    fireEvent.click(screen.getByRole('button', { name: actionName }));
    await waitFor(() => expect(order).toEqual(['save', actionName === '预览' ? 'preview' : 'validate']));
    expect(actionName === '预览' ? reportingApi.preview : reportingApi.validate).toHaveBeenCalledWith('101', expect.objectContaining({ expectedVersionNo: '8' }));
  });

  it('protects unsaved edits when going back and refreshing', async () => {
    const adapter = fakeAdapter();
    const onBack = vi.fn();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} onBack={onBack} />);
    await screen.findByText('月度销售报表');
    act(() => adapter.emit({ type: 'COMMAND_APPLIED', command: { type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 0, columnIndex: 0 }, value: { type: 'TEXT', value: '未保存' } } }));
    fireEvent.click(screen.getByRole('button', { name: '返回' }));
    expect(await screen.findByRole('button', { name: '继续编辑' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '继续编辑' }));
    expect(onBack).not.toHaveBeenCalled();
    const event = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(true);
  });

  it('blocks a router transition until the user confirms leaving a dirty draft', async () => {
    // Node's Request rejects jsdom AbortSignals; this route has no loaders or fetches.
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest {
      constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); }
    });
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    const router = createMemoryRouter([{ path: '/designer', element: <ReportDesigner reportId="101" adapter={adapter} /> }, { path: '/list', element: <p>报表列表</p> }], { initialEntries: ['/designer'] });
    render(<RouterProvider router={router} future={{ v7_startTransition: true }} />);
    await screen.findByText('月度销售报表');
    act(() => adapter.emit({ type: 'COMMAND_APPLIED', command: { type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 0, columnIndex: 0 }, value: { type: 'TEXT', value: '未保存' } } }));
    await act(async () => { await router.navigate('/list'); });
    expect(router.state.location.pathname).toBe('/designer');
    expect(screen.getByText('草稿未保存')).toBeInTheDocument();
    fireEvent.click(await screen.findByRole('button', { name: /离.*开/ }));
    expect(await screen.findByText('报表列表')).toBeInTheDocument();
    router.dispose();
  });

  it('does not display a preview as current after editing while its response is in flight', async () => {
    const adapter = fakeAdapter();
    let finishPreview!: (value: ReportPreviewResult) => void;
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({ definition: { ...draftDefinitionWithRevenueAndProfit(), parameters: [] } }));
    vi.spyOn(reportingApi, 'preview').mockImplementation(() => new Promise<ReportPreviewResult>((resolve) => { finishPreview = resolve; }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);
    await screen.findByText('月度销售报表');
    fireEvent.click(screen.getByRole('button', { name: '预览' }));
    await waitFor(() => expect(reportingApi.preview).toHaveBeenCalled());
    act(() => adapter.emit({ type: 'COMMAND_APPLIED', command: { type: 'SET_CELL_VALUE', sheetKey: 'summary', position: { rowIndex: 0, columnIndex: 0 }, value: { type: 'TEXT', value: '更新内容' } } }));
    await act(async () => { finishPreview({ cellValues: { old: { type: 'TEXT', value: '旧预览' } }, regionResults: {}, slotResults: {}, diagnostics: [], dependencies: [], datasetExecutionStamps: {} }); });
    expect(screen.queryByText('旧预览')).not.toBeInTheDocument();
    expect(screen.getByText('预览期间有新修改，请再次预览。')).toBeInTheDocument();
    expect(screen.getByText('草稿未保存')).toBeInTheDocument();
  });

  it.each([
    ['UNIVER_COMMAND_NOT_MAPPED', '当前画布操作尚不支持，草稿未发生变化。'],
    ['UNIVER_FORMULA_NOT_MAPPED', '公式无法解析，本次编辑已全部撤销。请检查公式和引用的单元格后重试。']
  ] as const)('warns about %s without modifying the draft', async (reason, warning) => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    adapter.emit({ type: 'UNSUPPORTED_COMMAND', reason });

    expect(await screen.findByText(warning)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
  });

  it('selects the first draft cell when the adapter has no active selection', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');

    await waitFor(() => expect(screen.getByLabelText('公式')).toBeEnabled());
  });

  it('shows hover hints for icon-only toolbar actions', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');

    await user.hover(screen.getByRole('button', { name: '预览' }));
    expect(await screen.findByText('预览报表结果')).toBeInTheDocument();

    const saveButton = screen.getByRole('button', { name: '保存草稿' });
    await user.hover(saveButton.parentElement ?? saveButton);
    expect(await screen.findByText('暂无修改可保存')).toBeInTheDocument();
  });

  it('explains unavailable BI dataset dependencies when loading the dataset catalog fails', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockRejectedValue(new ApiError(
      'server',
      'BI Dataset dependency is unavailable',
      500,
      'BI_DEPENDENCY_UNAVAILABLE'
    ));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([]);

    render(<ReportDesigner reportId="101" adapter={adapter} />);

    expect(await screen.findByText(/BI 数据集依赖不可用/)).toBeInTheDocument();
    expect(screen.queryByText('BI Dataset dependency is unavailable')).not.toBeInTheDocument();
  });

  it('wires the resource panel into the sidebar instead of count-only resource summaries', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');

    expect(screen.getByRole('button', { name: '新增参数' })).toBeEnabled();
    expect(screen.getByRole('button', { name: '新增数据集' })).toBeEnabled();
    expect(screen.getByLabelText('数据集')).toBeInTheDocument();
    expect(screen.getByLabelText('结果槽位')).toBeInTheDocument();
    expect(screen.queryByText('字段')).not.toBeInTheDocument();
  });

  it('configures a parameter, pinned Dataset, table Slot, and v2 renderer through the designer before saving and previewing', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    const preview: ReportPreviewResult = {
      cellValues: {},
      regionResults: {},
      slotResults: {
        sales_table: {
          slotKey: 'sales_table',
          type: 'TABLE' as const,
          value: {
            columns: [{ columnKey: 'region', valueType: 'TEXT' as const }, { columnKey: 'amount', valueType: 'NUMBER' as const }],
            rows: [{ values: { region: { type: 'TEXT', value: 'north' }, amount: { type: 'NUMBER', value: 12 } } }]
          }
        }
      },
      diagnostics: [], dependencies: [], datasetExecutionStamps: {}
    };
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(emptyLifecycleDraftVersion());
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([catalogDataset()]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([rendererCatalogItemV2()]);
    let savedDefinition = emptyLifecycleDefinition();
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => {
      savedDefinition = command.definition;
      return emptyLifecycleDraftVersion({ definition: savedDefinition, versionNo: '8' });
    });
    vi.spyOn(reportingApi, 'validate').mockImplementation(async () => emptyLifecycleDraftVersion({ definition: savedDefinition, validation: successfulValidation(), versionNo: '9' }));
    vi.spyOn(reportingApi, 'publish').mockResolvedValue({ id: '201', reportDefinitionId: '101', revisionNo: 7, versionNo: '9', status: 'PUBLISHED' });
    vi.spyOn(reportingApi, 'preview').mockResolvedValue(preview);
    const view = render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');

    await user.click(screen.getByRole('button', { name: '新增参数' }));
    await user.type(await screen.findByLabelText('参数键'), 'region');
    await user.click(screen.getByRole('button', { name: '保存参数' }));

    await user.click(screen.getByRole('button', { name: '新增数据集' }));
    await chooseSelectOption(user, '已发布数据集', 'SALES · v3');
    await user.type(screen.getByLabelText('数据集键'), 'sales');
    await user.type(screen.getByLabelText('参数 report_region'), 'PARAM(region)');
    await user.click(screen.getByRole('checkbox', { name: '字段 region' }));
    await user.click(screen.getByRole('checkbox', { name: '字段 amount' }));
    await chooseSelectOption(user, '排序字段', 'amount');
    await chooseSelectOption(user, '排序方向', '降序');
    await user.click(screen.getByRole('button', { name: '添加排序' }));
    await user.click(screen.getByRole('button', { name: '保存数据集' }));

    await user.click(screen.getByRole('button', { name: '新增结果槽位' }));
    await user.type(await screen.findByLabelText('槽位键'), 'sales_table');
    await chooseSelectOption(user, 'Slot 类型', '表格');
    await chooseSelectOption(user, '数据集来源', 'sales');
    await user.click(screen.getByRole('button', { name: '保存结果槽位' }));

    await user.click(screen.getByText('自定义页面'));
    await chooseSelectOption(user, 'Renderer', '经营日报 v2');
    await chooseSelectOption(user, 'Renderer 配置 density', 'COMPACT');
    await user.click(screen.getByRole('button', { name: '应用 Renderer 配置' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const expectedDefinition: ReportDefinitionPayload = {
      ...emptyLifecycleDefinition(),
      parameters: [{ parameterKey: 'region', valueType: 'TEXT', required: false, defaultValue: null }],
      datasets: [{
        datasetKey: 'sales', datasetVersionId: '101', maximumRows: 100,
        parameterBindings: { report_region: { type: 'PARAM_REF', parameterKey: 'region' } },
        selectedFields: ['region', 'amount'], orderBy: [{ fieldKey: 'amount', direction: 'DESC' }], uniqueLookupFields: []
      }],
      resultSlots: [{ slotKey: 'sales_table', type: 'TABLE', datasetKey: 'sales' }],
      presentation: {
        viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2',
        rendererConfig: { density: 'COMPACT', showSlotTitles: true, emptyText: '暂无数据', tablePageSize: 20 }
      }
    };
    await waitFor(() => expect(reportingApi.saveDraft).toHaveBeenCalledWith('101', {
      draftVersionId: '201', expectedVersionNo: '7', definition: expectedDefinition
    }));

    await user.click(screen.getByRole('button', { name: '预览' }));
    await waitFor(() => expect(reportingApi.preview).toHaveBeenCalledWith('101', {
      reportVersionId: '201', expectedVersionNo: '8', parameters: {}
    }));
    expect(view.container.querySelector('.operation-summary--compact')).toBeInTheDocument();
    expect(screen.getByText('north')).toBeInTheDocument();
    expect(screen.getByText('12')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '打印' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '校验' }));
    await waitFor(() => expect(reportingApi.validate).toHaveBeenCalledWith('101', {
      draftVersionId: '201', expectedVersionNo: '8'
    }));
    await screen.findByText('校验通过，可以发布。');
    await user.click(screen.getByRole('button', { name: '返回设计' }));
    const validatedDensity = screen.getByRole('combobox', { name: 'Renderer 配置 density' });
    expect(validatedDensity.closest('.ant-select')).toHaveTextContent('COMPACT');
    await user.click(screen.getByRole('button', { name: '发布' }));
    await user.click(await screen.findByRole('button', { name: '确认发布' }));
    await waitFor(() => expect(reportingApi.publish).toHaveBeenCalledWith('101', { expectedDraftVersionNo: '9' }));
    expect(await screen.findByText('报表已发布，当前草稿已结束。')).toBeInTheDocument();
  }, 60_000);

  it.each([
    ['ARCHIVED', '查看历史设计', '历史版本只读'],
    ['SEALED', '查看封存设计', '已封存只读'],
    ['WITHDRAWN', '查看撤销版本', '已撤销只读']
  ] as const)('loads %s history with its actual read-only status', async (status, actionLabel, readonlyLabel) => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    const historicalVersion = draftVersion({ id: '200', revisionNo: 5, status, versionNo: '1' });
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'listVersions').mockResolvedValue(page([
      versionSummary({ id: '201', revisionNo: 7, status: 'DRAFT', versionNo: '7' }),
      versionSummary({ id: '301', revisionNo: 6, status: 'PUBLISHED', versionNo: '2' }),
      versionSummary({ id: '200', revisionNo: 5, status, versionNo: '1' })
    ]));
    vi.spyOn(reportingApi, 'getVersion').mockResolvedValue(historicalVersion);
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '版本历史' }));

    await waitFor(() => expect(reportingApi.listVersions).toHaveBeenCalledWith('101', { pageNo: 1, pageSize: 20 }));
    expect(await screen.findByText('版本 7')).toBeInTheDocument();
    expect(await screen.findByText('版本 5')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: actionLabel }));

    await waitFor(() => expect(reportingApi.getVersion).toHaveBeenCalledWith('101', '200'));
    expect(await screen.findByText(readonlyLabel)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '保存草稿' })).not.toBeInTheDocument();
  });

  it('lets draft semantic expression cells be edited through the formula bar', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), definition: draftDefinitionWithSemanticCells() });
    vi.spyOn(reportingApi, 'saveDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');

    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'period',
        range: { startRowIndex: 1, startColumnIndex: 1, endRowIndex: 1, endColumnIndex: 1 }
      }
    }));

    const formulaInput = await screen.findByDisplayValue('CONCAT(PARAM(start_date), PARAM(end_date))');
    expect(formulaInput).toBeEnabled();

    await user.clear(formulaInput);
    await user.type(formulaInput, 'CONCAT(PARAM(end_date), PARAM(start_date))');
    await user.click(screen.getByRole('button', { name: '应用公式' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(findCell(definition, 'period')?.expression).toEqual({
      type: 'FUNCTION_CALL',
      functionKey: 'CONCAT',
      arguments: [
        { type: 'PARAM_REF', parameterKey: 'end_date' },
        { type: 'PARAM_REF', parameterKey: 'start_date' }
      ]
    });
  });

  it('inserts clicked cells into the active formula without switching the edited semantic cell', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'profit_rate',
        range: { startRowIndex: 3, startColumnIndex: 5, endRowIndex: 3, endColumnIndex: 5 }
      }
    }));

    const formulaInput = await screen.findByLabelText('公式');
    await user.click(formulaInput);
    await user.clear(formulaInput);
    await user.type(formulaInput, '=');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'revenue',
        range: { startRowIndex: 3, startColumnIndex: 1, endRowIndex: 3, endColumnIndex: 1 }
      }
    }));
    await waitFor(() => expect(formulaInput).toHaveValue('=B4'));
    await user.type(formulaInput, '+');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'profit',
        range: { startRowIndex: 3, startColumnIndex: 3, endRowIndex: 3, endColumnIndex: 3 }
      }
    }));
    await waitFor(() => expect(formulaInput).toHaveValue('=B4+D4'));

    await user.click(screen.getByRole('button', { name: '应用公式' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(findCell(definition, 'profit_rate')?.expression).toEqual({
      type: 'BINARY',
      operator: 'ADD',
      left: { type: 'CELL_REF', cellKey: 'revenue' },
      right: { type: 'CELL_REF', cellKey: 'profit' }
    });
    expect(findCell(definition, 'revenue')?.expression).toBeUndefined();
  });

  it('keeps a late address acknowledgement out of the formula while still inserting a real canvas click', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);
    await screen.findByText('月度销售报表');
    const address = screen.getByLabelText('单元格地址');
    vi.useFakeTimers();
    fireEvent.change(address, { target: { value: 'C7' } });
    fireEvent.keyDown(address, { key: 'Enter', keyCode: 13 });
    const selected = vi.mocked(adapter.execute).mock.calls.at(-1)![0];
    expect(selected.type).toBe('SELECT');
    const input = screen.getByLabelText('公式');
    fireEvent.change(input, { target: { value: '=300+7' } });
    // The earlier blank address and C7 both lack a cell key. They are distinct selections.
    const oldBlank = {
      sheetKey: 'summary',
      range: { startRowIndex: 1, startColumnIndex: 1, endRowIndex: 1, endColumnIndex: 1 }
    };
    act(() => adapter.emit({ type: 'COMMAND_APPLIED', command: { type: 'SELECT', selection: oldBlank } }));
    act(() => adapter.emit({ type: 'SELECTION_CHANGED', selection: oldBlank }));
    expect(input).toHaveValue('=300+7');
    act(() => { vi.advanceTimersByTime(1000); });
    act(() => adapter.emit({ type: 'COMMAND_APPLIED', command: selected }));
    expect(input).toHaveValue('=300+7');
    expect(address).toHaveValue('C7');
    fireEvent.change(input, { target: { value: '=300+7+' } });
    act(() => adapter.emit({ type: 'SELECTION_CHANGED', selection: {
      sheetKey: 'summary', activeCellKey: 'revenue',
      range: { startRowIndex: 3, startColumnIndex: 1, endRowIndex: 3, endColumnIndex: 1 }
    } }));
    expect(input).toHaveValue('=300+7+B4');
    fireEvent.keyDown(input, { key: 'Enter', keyCode: 13 });
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled();
  });

  it('deduplicates repeated selection events when inserting a formula reference', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'profit_rate',
        range: { startRowIndex: 3, startColumnIndex: 5, endRowIndex: 3, endColumnIndex: 5 }
      }
    }));

    const formulaInput = await screen.findByLabelText('公式');
    await user.click(formulaInput);
    await user.clear(formulaInput);
    await user.type(formulaInput, '=');
    const repeatedSelection: ReportCanvasSelection = {
      sheetKey: 'summary',
      activeCellKey: 'revenue',
      range: { startRowIndex: 3, startColumnIndex: 1, endRowIndex: 3, endColumnIndex: 1 }
    };

    act(() => adapter.emit({ type: 'SELECTION_CHANGED', selection: repeatedSelection }));
    act(() => adapter.emit({ type: 'COMMAND_APPLIED', command: { type: 'SELECT', selection: repeatedSelection } }));

    await waitFor(() => expect(formulaInput).toHaveValue('=B4'));
  });

  it('creates a semantic placeholder when a formula selects a blank cell reference', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'profit_rate',
        range: { startRowIndex: 3, startColumnIndex: 5, endRowIndex: 3, endColumnIndex: 5 }
      }
    }));

    const formulaInput = await screen.findByLabelText('公式');
    await user.click(formulaInput);
    await user.clear(formulaInput);
    await user.type(formulaInput, '=');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 4, startColumnIndex: 4, endRowIndex: 4, endColumnIndex: 4 }
      }
    }));
    await waitFor(() => expect(formulaInput).toHaveValue('=E5'));

    await user.click(screen.getByRole('button', { name: '应用公式' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(findCell(definition, 'cell_r5_c5')).toMatchObject({
      kind: 'PLACEHOLDER',
      valueType: 'NULL',
      position: { sheetKey: 'summary', rowIndex: 4, columnIndex: 4 }
    });
    expect(findCell(definition, 'profit_rate')?.expression).toEqual({ type: 'CELL_REF', cellKey: 'cell_r5_c5' });
  });

  it('clears the formula bar when the canvas selection moves to a blank cell and keeps it editable', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), definition: draftDefinitionWithSemanticCells() });
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'period',
        range: { startRowIndex: 1, startColumnIndex: 1, endRowIndex: 1, endColumnIndex: 1 }
      }
    }));
    expect(await screen.findByDisplayValue('CONCAT(PARAM(start_date), PARAM(end_date))')).toBeEnabled();

    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 2, startColumnIndex: 2, endRowIndex: 2, endColumnIndex: 2 }
      }
    }));

    expect(screen.getByLabelText('公式')).toHaveValue('');
    expect(screen.getByLabelText('公式')).toBeEnabled();
    expect(screen.queryByText('参数 start_date')).not.toBeInTheDocument();
  });

  it('lets users create a formula in a single blank canvas cell from the formula bar', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 9, startColumnIndex: 1, endRowIndex: 9, endColumnIndex: 1 }
      }
    }));

    const formulaInput = screen.getByLabelText('公式');
    expect(formulaInput).toBeEnabled();

    await user.type(formulaInput, '=B4+D4');
    await user.click(screen.getByRole('button', { name: '应用公式' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(findCell(definition, 'cell_r10_c2')).toMatchObject({
      kind: 'FORMULA',
      valueType: 'NUMBER',
      position: { sheetKey: 'summary', rowIndex: 9, columnIndex: 1 },
      expression: {
        type: 'BINARY',
        operator: 'ADD',
        left: { type: 'CELL_REF', cellKey: 'revenue' },
        right: { type: 'CELL_REF', cellKey: 'profit' }
      }
    });
  });

  it('keeps a blank formula target selected when inserting a clicked cell reference', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 9, startColumnIndex: 1, endRowIndex: 9, endColumnIndex: 1 }
      }
    }));

    const formulaInput = screen.getByLabelText('公式');
    await user.click(formulaInput);
    await user.type(formulaInput, '=');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'revenue',
        range: { startRowIndex: 3, startColumnIndex: 1, endRowIndex: 3, endColumnIndex: 1 }
      }
    }));
    await waitFor(() => expect(formulaInput).toHaveValue('=B4'));

    await user.click(screen.getByRole('button', { name: '应用公式' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(findCell(definition, 'cell_r10_c2')?.expression).toEqual({ type: 'CELL_REF', cellKey: 'revenue' });
  });

  it('does not append blank cell addresses when users only focus the formula bar and click grid cells', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 9, startColumnIndex: 1, endRowIndex: 9, endColumnIndex: 1 }
      }
    }));

    const formulaInput = screen.getByLabelText('公式');
    await user.click(formulaInput);
    expect(formulaInput).toHaveValue('');

    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 9, startColumnIndex: 2, endRowIndex: 9, endColumnIndex: 2 }
      }
    }));
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 9, startColumnIndex: 0, endRowIndex: 9, endColumnIndex: 0 }
      }
    }));

    expect(formulaInput).toHaveValue('');
  });

  it.each(['acknowledged', 'expired'] as const)('highlights formula dependencies and jumps to referenced cells after the selection guard is %s', async (completion) => {
    // The adapter does not echo SELECT commands; explicitly control both ways the guard ends.
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    try {
      const adapter = fakeAdapter();
      vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), definition: draftDefinitionWithFormulaDependencies() });
      await act(async () => { render(<ReportDesigner reportId="101" adapter={adapter} />); });
      expect(screen.getByText('月度销售报表')).toBeInTheDocument();
      act(() => adapter.emit({
        type: 'SELECTION_CHANGED',
        selection: {
          sheetKey: 'summary',
          activeCellKey: 'profit_rate',
          range: { startRowIndex: 3, startColumnIndex: 5, endRowIndex: 3, endColumnIndex: 5 }
        }
      }));

      expect(screen.getByText('公式依赖')).toBeInTheDocument();
      expect(screen.getByRole('button', { name: '定位依赖 利润 D4' })).toBeInTheDocument();
      expect(screen.getByText('参数 region')).toBeInTheDocument();
      expect(adapter.applyHighlights).toHaveBeenLastCalledWith([
        { sheetKey: 'summary', cellKey: 'profit', kind: 'FORMULA_DEPENDENCY' },
        { sheetKey: 'summary', cellKey: 'revenue', kind: 'FORMULA_DEPENDENCY' }
      ]);

      const revenueSelection: ReportCanvasSelection = {
        sheetKey: 'summary',
        activeCellKey: 'revenue',
        range: { startRowIndex: 3, startColumnIndex: 1, endRowIndex: 3, endColumnIndex: 1 }
      };
      const titleSelection: ReportCanvasSelection = {
        sheetKey: 'summary',
        activeCellKey: 'title',
        range: { startRowIndex: 0, startColumnIndex: 0, endRowIndex: 0, endColumnIndex: 0 }
      };
      const dependencyButton = screen.getByRole('button', { name: '定位依赖 收入 B4' });
      expect(dependencyButton).toBeEnabled();
      fireEvent.click(dependencyButton);
      expect(adapter.execute).toHaveBeenCalledWith({ type: 'SELECT', selection: revenueSelection });
      expect(screen.getByText('revenue')).toBeInTheDocument();

      act(() => adapter.emit({ type: 'SELECTION_CHANGED', selection: titleSelection }));
      expect(screen.getByText('revenue')).toBeInTheDocument();
      expect(screen.queryByText('title')).not.toBeInTheDocument();

      if (completion === 'acknowledged') {
        act(() => adapter.emit({ type: 'SELECTION_CHANGED', selection: revenueSelection }));
      } else {
        act(() => { vi.runOnlyPendingTimers(); });
      }
      act(() => adapter.emit({ type: 'SELECTION_CHANGED', selection: titleSelection }));
      expect(screen.getByText('title')).toBeInTheDocument();
      expect(screen.queryByText('revenue')).not.toBeInTheDocument();
    } finally {
      cleanup();
      vi.useRealTimers();
    }
  });

  it('keeps the formula dependency row mounted so the canvas stays in the stretch row', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');

    const dependencyBar = screen.getByLabelText('公式依赖');
    expect(within(dependencyBar).getByText('无依赖')).toBeInTheDocument();
    expect(screen.getByTestId('report-spreadsheet-canvas').parentElement?.previousElementSibling).toBe(dependencyBar);
  });

  it('adds a worksheet from the sheet tabs and saves it in the workbook draft', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '新增工作表' }));

    expect(screen.getByRole('button', { name: '工作表 2' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(definition.workbook.sheets.map((sheet) => [sheet.sheetKey, sheet.title])).toEqual([
      ['summary', '汇总'],
      ['sheet_2', '工作表 2']
    ]);
  });

  it('renames a worksheet from the sheet tab menu without changing the sheet key', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '工作表操作 汇总' }));
    await user.click(await screen.findByRole('menuitem', { name: /重命名工作表/ }));
    const renameInput = screen.getByLabelText('工作表名称 汇总');
    await user.clear(renameInput);
    await user.type(renameInput, '收入分析{Enter}');

    expect(screen.getByRole('button', { name: '收入分析' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(definition.workbook.sheets[0]).toMatchObject({ sheetKey: 'summary', title: '收入分析' });
  });

  it('deletes the active worksheet and switches to the adjacent worksheet', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), definition: draftDefinitionWithTwoSheets() });
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '明细' }));
    await user.click(screen.getByRole('button', { name: '工作表操作 明细' }));
    await user.click(await screen.findByRole('menuitem', { name: /删除工作表/ }));

    expect(screen.queryByRole('button', { name: '明细' })).not.toBeInTheDocument();
    expect(adapter.execute).toHaveBeenLastCalledWith({
      type: 'SELECT',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'revenue',
        range: { startRowIndex: 3, startColumnIndex: 1, endRowIndex: 3, endColumnIndex: 1 }
      }
    });

    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(definition.workbook.sheets.map((sheet) => sheet.sheetKey)).toEqual(['summary']);
  });

  it('keeps the last worksheet from being deleted', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '工作表操作 汇总' }));

    expect(await screen.findByRole('menuitem', { name: /删除工作表/ })).toHaveAttribute('aria-disabled', 'true');
  });

  it('applies common cell formatting from the designer toolbar to the selected semantic cell', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'revenue',
        range: { startRowIndex: 3, startColumnIndex: 1, endRowIndex: 3, endColumnIndex: 1 }
      }
    }));

    await user.click(screen.getByRole('button', { name: '粗体' }));
    await user.click(screen.getByRole('button', { name: '填充色' }));
    await user.click(screen.getByRole('menuitem', { name: '蓝色填充' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(findCell(definition, 'revenue')?.style).toEqual(expect.objectContaining({
      bold: true,
      fill: 'BLUE'
    }));
  });

  it('merges and unmerges the current canvas selection through semantic workbook commands', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({
      definition: draftDefinitionWithMergeRangeCells()
    }));
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'title_left',
        range: { startRowIndex: 0, startColumnIndex: 0, endRowIndex: 0, endColumnIndex: 2 }
      }
    }));

    await user.click(screen.getByRole('button', { name: '合并单元格' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    let definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(definition.workbook.sheets[0].mergedRanges).toEqual([{ startCellKey: 'title_left', endCellKey: 'title_right' }]);

    vi.mocked(reportingApi.saveDraft).mockClear();
    await user.click(screen.getByRole('button', { name: '取消合并' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(definition.workbook.sheets[0].mergedRanges).toEqual([]);
  });

  it('creates placeholder semantic cells when styling a blank canvas range', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 6, startColumnIndex: 6, endRowIndex: 7, endColumnIndex: 7 }
      }
    }));

    expect(screen.getByRole('button', { name: '填充色' })).toBeEnabled();
    await user.click(screen.getByRole('button', { name: '填充色' }));
    await user.click(screen.getByRole('menuitem', { name: '绿色填充' }));

    expect(await screen.findByText('cell_r7_c7')).toBeInTheDocument();
    expect(screen.queryByText('选择一个单元格')).not.toBeInTheDocument();
    expect(screen.getAllByLabelText('属性填充色')[0]).toHaveTextContent('绿色填充');

    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    const createdCells = definition.workbook.sheets[0].cells.filter((candidate) => candidate.position.rowIndex >= 6
      && candidate.position.rowIndex <= 7
      && candidate.position.columnIndex >= 6
      && candidate.position.columnIndex <= 7);
    expect(createdCells).toHaveLength(4);
    expect(createdCells).toEqual(expect.arrayContaining([
      expect.objectContaining({ cellKey: 'cell_r7_c7', kind: 'PLACEHOLDER', valueType: 'NULL', style: expect.objectContaining({ fill: 'GREEN' }) }),
      expect.objectContaining({ cellKey: 'cell_r8_c8', kind: 'PLACEHOLDER', valueType: 'NULL', style: expect.objectContaining({ fill: 'GREEN' }) })
    ]));
  });

  it('keeps a typed blank-cell header when styling the same canvas cell', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 6, startColumnIndex: 6, endRowIndex: 6, endColumnIndex: 6 }
      }
    }));
    act(() => adapter.emit({
      type: 'COMMAND_APPLIED',
      command: {
        type: 'SET_CELL_VALUE',
        sheetKey: 'summary',
        position: { rowIndex: 6, columnIndex: 6 },
        value: { type: 'TEXT', value: '销售表头' }
      }
    } as unknown as ReportCanvasEvent));

    await user.click(screen.getByRole('button', { name: '填充色' }));
    await user.click(screen.getByRole('menuitem', { name: '黄色填充' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(findCell(definition, 'cell_r7_c7')).toMatchObject({
      kind: 'VALUE',
      valueType: 'TEXT',
      literal: { type: 'TEXT', value: '销售表头' },
      style: expect.objectContaining({ fill: 'YELLOW' })
    });
  });

  it('creates placeholder semantic endpoints when merging a blank canvas range', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 8, startColumnIndex: 1, endRowIndex: 8, endColumnIndex: 3 }
      }
    }));

    expect(screen.getByRole('button', { name: '合并单元格' })).toBeEnabled();
    await user.click(screen.getByRole('button', { name: '合并单元格' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(definition.workbook.sheets[0].mergedRanges).toEqual([{ startCellKey: 'cell_r9_c2', endCellKey: 'cell_r9_c4' }]);
    expect(findCell(definition, 'cell_r9_c2')).toMatchObject({ kind: 'PLACEHOLDER', valueType: 'NULL' });
    expect(findCell(definition, 'cell_r9_c4')).toMatchObject({ kind: 'PLACEHOLDER', valueType: 'NULL' });
  });

  it('rejects merges that cross repeat region boundaries', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({
      definition: draftDefinitionWithRepeatRegion()
    }));
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'before_region',
        range: { startRowIndex: 1, startColumnIndex: 0, endRowIndex: 2, endColumnIndex: 1 }
      }
    }));

    await user.click(screen.getByRole('button', { name: '合并单元格' }));

    expect(await screen.findByText('不能跨重复区域边界合并单元格。')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
    expect(reportingApi.saveDraft).not.toHaveBeenCalled();
  });

  it('adds a repeat region at the current blank canvas selection instead of falling back to the merged header', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({
      definition: draftDefinitionWithMergedHeaderAndRepeatRegion()
    }));
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 9, startColumnIndex: 1, endRowIndex: 9, endColumnIndex: 1 }
      }
    }));

    await user.click(screen.getByRole('button', { name: '添加区域' }));
    expect(screen.queryByText('REPORT_REPEAT_REGION_CROSS_BOUNDARY_MERGE')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    const addedRegion = definition.workbook.sheets[0].repeatRegions.find((region) => region.regionKey === 'repeat_region_2');
    expect(addedRegion).toMatchObject({
      itemBand: { startRowIndex: 9, endRowIndex: 9 },
      layout: { startColumnIndex: 1, endColumnIndex: 1 }
    });
    expect(findCell(definition, 'repeat_region_2_9_1')).toMatchObject({
      kind: 'PLACEHOLDER',
      position: { sheetKey: 'summary', rowIndex: 9, columnIndex: 1 }
    });
  });

  it('copies and pastes cell formatting without copying formula semantics', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({
      definition: draftDefinitionWithFormattedCells()
    }));
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'formatted_source',
        range: { startRowIndex: 1, startColumnIndex: 1, endRowIndex: 1, endColumnIndex: 1 }
      }
    }));
    await user.click(screen.getByRole('button', { name: '复制格式' }));
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'plain_target',
        range: { startRowIndex: 1, startColumnIndex: 3, endRowIndex: 1, endColumnIndex: 3 }
      }
    }));

    await user.click(screen.getByRole('button', { name: '粘贴格式' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(findCell(definition, 'plain_target')?.style).toEqual(expect.objectContaining({
      bold: true,
      italic: true,
      horizontalAlignment: 'CENTER',
      verticalAlignment: 'MIDDLE',
      border: 'THICK',
      fill: 'YELLOW'
    }));
    expect(findCell(definition, 'plain_target')?.expression).toBeUndefined();
  });

  it('clears selected cell formatting back to default presentation', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion({
      definition: draftDefinitionWithFormattedCells()
    }));
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => draftVersion({ definition: command.definition }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        activeCellKey: 'formatted_source',
        range: { startRowIndex: 1, startColumnIndex: 1, endRowIndex: 1, endColumnIndex: 1 }
      }
    }));

    await user.click(screen.getByRole('button', { name: '清除格式' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(findCell(definition, 'formatted_source')?.style).toEqual({
      numberFormat: null,
      dateFormat: null,
      bold: false,
      italic: false,
      horizontalAlignment: 'LEFT',
      verticalAlignment: 'TOP',
      border: 'NONE',
      fill: 'NONE',
      visible: true
    });
  });

  it('does not mark a draft dirty when the canvas reports a selection command', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    act(() => adapter.emit({
      type: 'COMMAND_APPLIED',
      command: {
        type: 'SELECT',
        selection: {
          sheetKey: 'summary',
          activeCellKey: 'profit',
          range: { startRowIndex: 3, startColumnIndex: 3, endRowIndex: 3, endColumnIndex: 3 }
        }
      }
    }));

    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
  });

  it('prevents a concurrent save and keeps newer edits unvalidated when an older validation finishes', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    const validation = deferred<ReportVersionDetail>();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'validate').mockReturnValue(validation.promise);
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_id, command) => ({ ...draftVersion(), definition: command.definition, versionNo: '9' }));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '校验' }));
    adapter.emit({
      type: 'SELECTION_CHANGED',
      selection: { sheetKey: 'summary', activeCellKey: 'profit_rate', range: { startRowIndex: 3, startColumnIndex: 5, endRowIndex: 3, endColumnIndex: 5 } }
    });
    await waitFor(() => expect(screen.getByLabelText('公式')).toBeEnabled());
    await user.clear(screen.getByLabelText('公式'));
    await user.type(screen.getByLabelText('公式'), '=D4/B4');
    await user.click(screen.getByRole('button', { name: '应用公式' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));
    expect(reportingApi.saveDraft).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();

    await act(async () => {
      validation.resolve({ ...draftVersion(), validation: successfulValidation(), versionNo: '8' });
      await validation.promise;
    });

    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    expect(screen.getByText('草稿未保存')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(reportingApi.saveDraft).toHaveBeenCalledWith('101', expect.objectContaining({ expectedVersionNo: '8' })));
  });

  it('renders preview repeat regions as structured tables', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'preview').mockResolvedValue({
      cellValues: {},
      regionResults: {
        orders: {
          regionKey: 'orders',
          rows: [{ rowIndex: 0, rowKey: { type: 'TEXT', value: 'north' }, sourceValues: { area: { type: 'TEXT', value: 'North' } }, calculatedCells: { total: { type: 'NUMBER', value: 120 } } }],
          groups: [],
          regionAggregates: {}
        }
      },
      slotResults: {}, diagnostics: [], dependencies: [], datasetExecutionStamps: {}
    });
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '预览' }));
    await user.click(await screen.findByText('计算明细'));

    expect(await screen.findByText('orders')).toBeInTheDocument();
    const table = screen.getByRole('table', { name: 'orders 预览表格' });
    expect(table).toBeInTheDocument();
    expect(screen.getByRole('columnheader', { name: '行号' })).toBeInTheDocument();
    expect(screen.getByRole('columnheader', { name: '行键' })).toBeInTheDocument();
    expect(screen.getByRole('columnheader', { name: 'area' })).toBeInTheDocument();
    expect(screen.getByRole('columnheader', { name: 'total' })).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: '1' })).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: 'north' })).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: 'North' })).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: '120' })).toBeInTheDocument();
  });

  it('shows a friendly message when preview request parameters are rejected', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'preview')
      .mockRejectedValue(new ApiError('validation', 'REPORT_INVALID_REQUEST', 400, 'REPORT_INVALID_REQUEST'));
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '预览' }));

    expect(await screen.findByText('预览请求参数不合法，请刷新页面后重试。')).toBeInTheDocument();
    expect(screen.queryByText('REPORT_INVALID_REQUEST')).not.toBeInTheDocument();
  });

  it('renders NULL preview parameters as non-editable null values and submits the exact NULL scalar', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({
      ...draftVersion(),
      definition: {
        ...draftDefinitionWithRevenueAndProfit(),
        parameters: [{ parameterKey: 'optional_note', valueType: 'NULL', required: false, defaultValue: { type: 'NULL' } }]
      }
    });
    vi.spyOn(reportingApi, 'preview').mockResolvedValue({
      cellValues: {}, regionResults: {}, slotResults: {}, diagnostics: [], dependencies: [], datasetExecutionStamps: {}
    });
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    const nullParameter = screen.getByLabelText('optional_note');
    await user.type(nullParameter, 'must not be submitted');
    await user.click(screen.getByRole('button', { name: '预览' }));

    await waitFor(() => expect(reportingApi.preview).toHaveBeenCalledWith('101', expect.objectContaining({
      parameters: { optional_note: { type: 'NULL' } }
    })));
    expect(nullParameter).toBeDisabled();
  });

  it('lets users inspect and copy truncated preview cell values', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: { writeText }
    });
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'preview').mockResolvedValue({
      cellValues: {
        note_value: { type: 'TEXT', value: '内部参数已脱敏，show_target=true，需要完整悬浮显示并支持复制' }
      },
      regionResults: {},
      slotResults: {}, diagnostics: [], dependencies: [], datasetExecutionStamps: {}
    });
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '预览' }));
    await user.click(await screen.findByText('计算明细'));

    await user.hover(await screen.findByText('内部参数已脱敏，show_target=true，需要完整悬浮显示并支持复制'));
    expect(await screen.findAllByText('内部参数已脱敏，show_target=true，需要完整悬浮显示并支持复制')).toHaveLength(2);

    await user.click(screen.getByRole('button', { name: '复制 note value' }));

    expect(writeText).toHaveBeenCalledWith('内部参数已脱敏，show_target=true，需要完整悬浮显示并支持复制');
    expect(await screen.findByText('已复制 note value')).toBeInTheDocument();
    const preview = screen.getByRole('region', { name: '用户呈现预览' }).parentElement!;
    expect(within(preview).queryByText('已复制 note value')).not.toBeInTheDocument();
  });

  it('keeps wide preview repeat regions horizontally scrollable instead of squeezing columns', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'preview').mockResolvedValue({
      cellValues: {},
      regionResults: {
        sales_region: {
          regionKey: 'sales_region',
          rows: [{
            rowIndex: 0,
            rowKey: { type: 'TEXT', value: '1001' },
            sourceValues: {
              sale_id: { type: 'TEXT', value: '1001' },
              region: { type: 'TEXT', value: '华东' },
              product_code: { type: 'TEXT', value: 'P-A' },
              product_name: { type: 'TEXT', value: '智能表单标准版' },
              quantity: { type: 'NUMBER', value: 12 },
              revenue: { type: 'NUMBER', value: 15600 },
              cost: { type: 'NUMBER', value: 8200 }
            },
            calculatedCells: {
              row_category: { type: 'TEXT', value: '标准产品' },
              row_cost: { type: 'NUMBER', value: 8200 },
              row_date: { type: 'TEXT', value: '2026-08-01 ~ 2026-08-31' },
              row_margin_status: { type: 'TEXT', value: '达标' },
              row_product: { type: 'TEXT', value: '标准版展示别名' },
              row_quantity: { type: 'NUMBER', value: 12 },
              row_rate: { type: 'NUMBER', value: 1 },
              row_region: { type: 'TEXT', value: '华东' },
              row_revenue: { type: 'NUMBER', value: 15600 }
            }
          }],
          groups: [],
          regionAggregates: {}
        }
      },
      slotResults: {}, diagnostics: [], dependencies: [], datasetExecutionStamps: {}
    });
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '预览' }));
    await user.click(await screen.findByText('计算明细'));

    const table = await screen.findByRole('table', { name: 'sales_region 预览表格' });

    expect(table).toHaveStyle({ minWidth: '2880px' });
    expect(screen.getByRole('columnheader', { name: 'product name' })).toHaveStyle({ minWidth: '160px' });
    await user.hover(screen.getByRole('cell', { name: '智能表单标准版' }));
    expect(await screen.findAllByText('智能表单标准版')).toHaveLength(2);
  });

  it('renders designer preview with the same workbook result surface as formal snapshots', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({
      ...draftVersion(),
      definition: draftDefinitionWithTableSlot()
    });
    vi.spyOn(reportingApi, 'getSnapshotSlot').mockRejectedValue(new Error('preview must not load persisted snapshot slots'));
    vi.spyOn(reportingApi, 'preview').mockResolvedValue({
      cellValues: {
        revenue: { type: 'NUMBER', value: 8800 },
        profit: { type: 'NUMBER', value: 3200 }
      },
      regionResults: {},
      slotResults: {
        sales_lines: {
          slotKey: 'sales_lines',
          type: 'TABLE',
          value: {
            columns: [{ columnKey: 'amount', valueType: 'NUMBER' }],
            rows: [{ values: { amount: { type: 'NUMBER', value: 120 } } }]
          }
        }
      },
      diagnostics: [],
      dependencies: [],
      datasetExecutionStamps: {}
    });
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '预览' }));

    expect(await screen.findByRole('heading', { name: '汇总' })).toBeVisible();
    expect(screen.getByRole('heading', { name: '预览结果' })).toBeInTheDocument();
    expect(screen.getByRole('region', { name: '汇总 工作簿' })).toBeInTheDocument();
    expect(screen.getByText('8800')).toBeInTheDocument();
    const slot = await screen.findByTestId('report-table-slot-sales_lines');
    expect(within(slot).getByRole('columnheader', { name: 'amount' })).toBeInTheDocument();
    expect(within(slot).getByText('120')).toBeInTheDocument();
    expect(reportingApi.getSnapshotSlot).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: '导出 XLSX' })).not.toBeInTheDocument();
  });

  it('lets users preview a published read-only design with parameters without creating a draft', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getPublishedByCode').mockResolvedValue(publishedVersion({
      definition: draftDefinitionWithSemanticCells()
    }));
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue(reportSummary({
      currentDraftVersionId: null,
      currentPublishedVersionId: '301',
      versionNo: '4'
    }));
    vi.spyOn(reportingApi, 'createDraft').mockResolvedValue(draftVersion({ id: '401', revisionNo: 8, versionNo: '1' }));
    vi.spyOn(reportingApi, 'preview').mockResolvedValue({
      cellValues: { period: { type: 'TEXT', value: '2026-08-01 ~ 2026-08-31' } },
      regionResults: {},
      slotResults: {},
      diagnostics: [],
      dependencies: [],
      datasetExecutionStamps: {}
    });

    render(<ReportDesigner publishedReportCode="monthly-sales" readOnly adapter={adapter} />);

    expect(await screen.findByText('已发布只读')).toBeInTheDocument();
    expect(adapter.setReadOnly).toHaveBeenLastCalledWith(true);
    await user.type(screen.getByLabelText('start_date'), '2026-08-01');
    await user.type(screen.getByLabelText('end_date'), '2026-08-31');
    await user.click(screen.getByRole('button', { name: '预览' }));

    await waitFor(() => expect(reportingApi.preview).toHaveBeenCalledWith('101', {
      reportVersionId: '301',
      expectedVersionNo: '2',
      parameters: {
        start_date: { type: 'DATE', value: '2026-08-01' },
        end_date: { type: 'DATE', value: '2026-08-31' }
      }
    }));
    expect(reportingApi.createDraft).not.toHaveBeenCalled();
    expect(await screen.findByText('2026-08-01 ~ 2026-08-31')).toBeInTheDocument();
  });

  it('preserves the draft and explains why a managed report cannot be published locally', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), validation: successfulValidation() });
    vi.spyOn(reportingApi, 'publish')
      .mockRejectedValueOnce(new ApiError('server', 'REPORT_MANAGED_RELEASE_REQUIRED', 409, 'REPORT_STATE_CONFLICT'));
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} />);

    await user.click(await screen.findByRole('button', { name: '发布' }));
    await user.click(await screen.findByRole('button', { name: '确认发布' }));
    expect(await screen.findByText('此报表由发布中心管理，无法直接发布。草稿已保留。')).toBeVisible();
    expect(screen.getByText('月度销售报表')).toBeVisible();
    expect(screen.queryByRole('button', { name: '前往运行' })).not.toBeInTheDocument();
  });

  it('guides users to revalidate when publishing dependencies changed and clears stale warnings after success', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), validation: successfulValidation() });
    vi.spyOn(reportingApi, 'validate').mockResolvedValue({ ...draftVersion(), validation: successfulValidation(), versionNo: '8' });
    vi.spyOn(reportingApi, 'publish')
      .mockRejectedValueOnce(new ApiError('validation', 'REPORT_DEPENDENCY_CHANGED', 422, 'REPORT_DEPENDENCY_CHANGED'))
      .mockResolvedValueOnce({ id: '201', reportDefinitionId: '101', revisionNo: 2, versionNo: '1', status: 'PUBLISHED' });
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '发布' }));
    await user.click(await screen.findByRole('button', { name: '确认发布' }));

    expect(await screen.findByText('报表依赖已变化，请重新校验后再发布。')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '校验' }));

    expect(await screen.findByText('校验通过，可以发布。')).toBeInTheDocument();
    expect(screen.queryByText('报表依赖已变化，请重新校验后再发布。')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '发布' }));
    await user.click(await screen.findByRole('button', { name: '确认发布' }));

    expect(await screen.findByText('报表已发布，当前草稿已结束。')).toBeInTheDocument();
    expect(screen.queryByText('报表依赖已变化，请重新校验后再发布。')).not.toBeInTheDocument();
  });

  it('reports a failed validation count and keeps publish blocked for local Slot graph errors', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion({ definition: {
      ...draftDefinitionWithRevenueAndProfit(),
      resultSlots: [{ slotKey: 'broken', type: 'SCALAR', cellKey: 'missing_cell' }]
    } }), validation: successfulValidation() });
    vi.spyOn(reportingApi, 'validate').mockResolvedValue({ ...draftVersion(), validation: {
      successful: false, definitionContentDigest: 'digest', compiledPlanDigest: 'plan', dependencies: [],
      issues: [{ code: 'REPORT_SLOT_BACKEND_INVALID', message: 'ignored', location: 'resultSlots/broken/cellKey', logicalPath: ['resultSlots', 'broken', 'cellKey'] }], validatedAt: '2026-08-22T00:00:00Z'
    } });
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '校验' }));
    expect(await screen.findByText('校验未通过，共 1 项')).toBeInTheDocument();
  });

  it('discards a pending history selection after closing and reopening the version drawer', async () => {
    const user = userEvent.setup();
    const read = deferred<ReportVersionDetail>();
    const prior = versionSummary({ id: '200', revisionNo: 5, status: 'ARCHIVED' });
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersion());
    vi.spyOn(reportingApi, 'listVersions').mockResolvedValue(page([versionSummary(), prior]));
    vi.spyOn(reportingApi, 'getVersion').mockReturnValue(read.promise);
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} />);

    const history = await screen.findByRole('button', { name: '版本历史' });
    await user.click(history);
    const inspect = await screen.findByRole('button', { name: '查看历史设计' });
    await user.click(inspect);
    expect(inspect).toBeDisabled();
    await user.click(within(screen.getByRole('dialog')).getAllByRole('button', { name: '关闭' }).at(-1)!);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await user.click(history);
    expect(await screen.findByRole('button', { name: '查看历史设计' })).toBeEnabled();
    await act(async () => { read.resolve(draftVersion(prior)); await read.promise; });
    expect(screen.getByRole('dialog', { name: '版本历史' })).toBeVisible();
    expect(screen.getByRole('button', { name: '当前正在查看' })).toBeDisabled();
    expect(screen.queryByText('历史版本只读')).not.toBeInTheDocument();
  });

  it('shows the current published design read-only when the editable draft no longer exists', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockRejectedValue(new ApiError('validation', 'REPORT_NOT_FOUND', 404, 'REPORT_NOT_FOUND'));
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue(reportSummary({ currentDraftVersionId: null, currentPublishedVersionId: '301', versionNo: '4' }));
    vi.spyOn(reportingApi, 'getVersion').mockResolvedValue(publishedVersion());
    vi.spyOn(reportingApi, 'createDraft').mockResolvedValue(draftVersion({ id: '401', revisionNo: 8, versionNo: '1' }));

    render(<ReportDesigner reportId="101" adapter={adapter} />);

    expect(await screen.findByText('月度销售报表')).toBeInTheDocument();
    expect(screen.getByText('已发布只读')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '新增版本' })).toBeEnabled();
    expect(screen.queryByRole('button', { name: '保存草稿' })).not.toBeInTheDocument();
    expect(reportingApi.createDraft).not.toHaveBeenCalled();

    await user.click(screen.getByRole('button', { name: '新增版本' }));

    expect(reportingApi.createDraft).toHaveBeenCalledWith('101', {
      expectedDefinitionVersionNo: '4',
      sourceVersionId: '301'
    });
    expect(await screen.findByText('草稿')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
  });

  it('offers continuing the existing draft from a published design when a draft already exists', async () => {
    const user = userEvent.setup();
    const onOpenDraft = vi.fn();
    vi.spyOn(reportingApi, 'getPublishedByCode').mockResolvedValue(publishedVersion());
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue(reportSummary({ currentDraftVersionId: '401', currentPublishedVersionId: '301', versionNo: '5' }));
    vi.spyOn(reportingApi, 'createDraft').mockResolvedValue(draftVersion({ id: '402' }));

    render(<ReportDesigner publishedReportCode="monthly-sales" readOnly adapter={fakeAdapter()} onOpenDraft={onOpenDraft} />);

    expect(await screen.findByText('已发布只读')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '新增版本' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '继续编辑草稿' }));

    expect(onOpenDraft).toHaveBeenCalledWith('101');
    expect(reportingApi.createDraft).not.toHaveBeenCalled();
  });

  it('shows a friendly terminal state when neither draft nor published design exists', async () => {
    const user = userEvent.setup();
    const onBack = vi.fn();
    vi.spyOn(reportingApi, 'getDraft').mockRejectedValue(new ApiError('validation', 'REPORT_NOT_FOUND', 404, 'REPORT_NOT_FOUND'));
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue(reportSummary({ currentDraftVersionId: null, currentPublishedVersionId: null, versionNo: '2' }));

    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} onBack={onBack} />);

    expect(await screen.findByText('没有可用设计版本')).toBeInTheDocument();
    expect(screen.getByText('当前报表没有草稿，也没有可查看的发布版本。')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '返回报表列表' }));

    expect(onBack).toHaveBeenCalledOnce();
  });

  it('keeps publishing disabled when the backend renderer contract differs from the local registration', async () => {
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), validation: successfulValidation(), definition: {
      ...draftDefinitionWithRevenueAndProfit(),
      presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v1', rendererConfig: {} }
    } });
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([{
      rendererKey: 'operation_summary', contractVersion: 'v1', displayName: '经营日报',
      requiredSlots: [{ slotKey: 'revenue_table', slotType: 'TABLE' }], optionalSlots: [], capabilities: ['SCREEN'], configSchema: {}, defaultConfig: {}
    }]);
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('Renderer 注册不兼容：requiredSlots 与本地注册不一致');

    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
  });

  it('retries only the renderer catalog without dropping unsaved edits or bypassing publication checks', async () => {
    const user = userEvent.setup();
    const pending = deferred<ReportRendererCatalogItem[]>();
    const definition: ReportDefinitionPayload = {
      ...draftDefinitionWithRevenueAndProfit(),
      presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v1', rendererConfig: {} }
    };
    const read = vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), definition, validation: successfulValidation() });
    const data = vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    const renderer = vi.spyOn(reportingApi, 'listRendererCatalog')
      .mockRejectedValueOnce(new Error('private catalog response'))
      .mockReturnValueOnce(pending.promise);
    const save = vi.spyOn(reportingApi, 'saveDraft');
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} />);

    const retry = await screen.findByRole('button', { name: '重新加载视图目录' });
    expect(screen.queryByText('private catalog response')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    await user.clear(screen.getByLabelText('公式'));
    await user.type(screen.getByLabelText('公式'), '=1');
    await user.keyboard('{Enter}');
    expect(retry).toBeInTheDocument();
    const datasetCalls = data.mock.calls.length;
    await user.click(retry);
    expect(await screen.findByText('Renderer 目录正在加载，暂时无法发布自定义视图')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重新加载视图目录' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    await act(async () => { pending.resolve([rendererCatalogItem()]); });

    expect(screen.queryByText(/Renderer 目录加载失败|Renderer 目录正在加载/)).not.toBeInTheDocument();
    expect(screen.getByLabelText('公式')).toHaveValue('=1');
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    expect(renderer).toHaveBeenCalledTimes(2);
    expect(read).toHaveBeenCalledOnce();
    expect(data).toHaveBeenCalledTimes(datasetCalls);
    expect(save).not.toHaveBeenCalled();
  });

  it('keeps renderer retry available until a clean, validated draft can be published again', async () => {
    const definition: ReportDefinitionPayload = {
      ...draftDefinitionWithRevenueAndProfit(),
      presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v1', rendererConfig: {} }
    };
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), definition, validation: successfulValidation() });
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    const renderer = vi.spyOn(reportingApi, 'listRendererCatalog')
      .mockRejectedValueOnce(new Error('offline'))
      .mockRejectedValueOnce(new Error('unavailable'))
      .mockResolvedValueOnce([rendererCatalogItem()]);
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} />);

    for (const count of [1, 2]) {
      const retry = await screen.findByRole('button', { name: '重新加载视图目录' });
      expect(renderer).toHaveBeenCalledTimes(count);
      expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
      fireEvent.click(retry);
    }
    await waitFor(() => expect(screen.getByRole('button', { name: '发布' })).toBeEnabled());
    expect(screen.queryByText('报表视图目录加载失败')).not.toBeInTheDocument();
    expect(renderer).toHaveBeenCalledTimes(3);
  });

  it('blocks publishing but still allows saving when the renderer catalog request fails', async () => {
    const user = userEvent.setup();
    const definition: ReportDefinitionPayload = {
      ...draftDefinitionWithRevenueAndProfit(),
      presentation: {
        viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2',
        rendererConfig: { density: 'COMPACT', showSlotTitles: true, emptyText: '暂无数据', tablePageSize: 20 }
      }
    };
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), definition, validation: successfulValidation() });
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockRejectedValue(new ApiError(
      'server', 'renderer catalog unavailable', 500, 'REPORT_RENDERER_CATALOG_UNAVAILABLE'
    ));
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => ({
      ...draftVersion(), definition: command.definition, validation: successfulValidation(), versionNo: '8'
    }));
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} />);

    expect(await screen.findByText('Renderer 目录加载失败，暂时无法发布自定义视图')).toBeInTheDocument();
    await user.clear(screen.getByLabelText('公式'));
    await user.type(screen.getByLabelText('公式'), '=1');
    await user.keyboard('{Enter}');

    expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(reportingApi.saveDraft).toHaveBeenCalledOnce());
  });

  it('blocks publishing but still allows saving when a previously selected renderer identity disappears', async () => {
    const user = userEvent.setup();
    const definition: ReportDefinitionPayload = {
      ...draftDefinitionWithRevenueAndProfit(),
      presentation: {
        viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2',
        rendererConfig: { density: 'COMPACT', showSlotTitles: true, emptyText: '暂无数据', tablePageSize: 20 }
      }
    };
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), definition, validation: successfulValidation() });
    vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([rendererCatalogItem()]);
    vi.spyOn(reportingApi, 'saveDraft').mockImplementation(async (_reportId, command) => ({
      ...draftVersion(), definition: command.definition, validation: successfulValidation(), versionNo: '8'
    }));
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} />);

    expect(await screen.findByText('当前 Renderer 身份不在目录中，无法发布')).toBeInTheDocument();
    await user.clear(screen.getByLabelText('公式'));
    await user.type(screen.getByLabelText('公式'), '=1');
    await user.keyboard('{Enter}');

    expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(reportingApi.saveDraft).toHaveBeenCalledOnce());
  });

  it('allows saving a dirty draft with local renderer config errors but blocks publish', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), validation: successfulValidation(), definition: {
      ...draftDefinitionWithRevenueAndProfit(),
      presentation: {
        viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2',
        rendererConfig: { density: 'WIDE', showSlotTitles: true, emptyText: '暂无数据', tablePageSize: 20 }
      }
    } });
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([rendererCatalogItemV2()]);
    vi.spyOn(reportingApi, 'saveDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={fakeAdapter()} />);

    await screen.findByText('值不在允许范围内');
    await user.clear(screen.getByLabelText('公式'));
    await user.type(screen.getByLabelText('公式'), '=1');
    await user.keyboard('{Enter}');

    expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(reportingApi.saveDraft).toHaveBeenCalled());
  });

  it('saves an applied renderer configuration', async () => {
    const user = userEvent.setup();
    const adapter = fakeAdapter();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue({ ...draftVersion(), definition: {
      ...draftDefinitionWithRevenueAndProfit(),
      presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v1', rendererConfig: {} }
    } });
    vi.spyOn(reportingApi, 'listRendererCatalog').mockResolvedValue([rendererCatalogItem()]);
    vi.spyOn(reportingApi, 'saveDraft').mockResolvedValue(draftVersion());
    render(<ReportDesigner reportId="101" adapter={adapter} />);

    await screen.findByText('月度销售报表');
    await user.click(screen.getByRole('button', { name: '新增 Renderer 配置' }));
    await user.type(screen.getByLabelText('Renderer 配置键 1'), 'theme');
    await user.type(screen.getByLabelText('Renderer 配置值 1'), 'compact');
    await user.click(screen.getByRole('button', { name: '应用 Renderer 配置' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    await waitFor(() => expect(reportingApi.saveDraft).toHaveBeenCalledWith('101', expect.objectContaining({
      definition: expect.objectContaining({
        presentation: expect.objectContaining({ rendererConfig: { theme: 'compact' } })
      })
    })));
  });
});

function draftVersion(overrides: Partial<ReportVersionDetail> = {}): ReportVersionDetail {
  return {
    id: '201', reportDefinitionId: '101', revisionNo: 7, status: 'DRAFT', definitionContentDigest: 'digest',
    validation: null, versionNo: '7', createdAt: '2026-08-22T00:00:00Z', updatedAt: '2026-08-22T00:00:00Z',
    definition: draftDefinitionWithRevenueAndProfit(),
    ...overrides
  };
}

function emptyLifecycleDraftVersion(overrides: Partial<ReportVersionDetail> = {}): ReportVersionDetail {
  return draftVersion({ definition: emptyLifecycleDefinition(), ...overrides });
}

function publishedVersion(overrides: Partial<ReportVersionDetail> = {}): ReportVersionDetail {
  return draftVersion({
    id: '301',
    status: 'PUBLISHED',
    revisionNo: 7,
    versionNo: '2',
    publishedAt: '2026-08-23T00:00:00Z',
    ...overrides
  });
}

function reportSummary(overrides: Partial<ReportDefinitionSummary> = {}): ReportDefinitionSummary {
  return {
    id: '101',
    code: 'monthly-sales',
    name: '月度销售报表',
    enabled: true,
    currentDraftVersionId: null,
    currentPublishedVersionId: '301',
    versionNo: '4',
    createdAt: '2026-08-22T00:00:00Z',
    updatedAt: '2026-08-23T00:00:00Z',
    ...overrides
  };
}

function versionSummary(overrides: Partial<ReportVersionSummary> = {}): ReportVersionSummary {
  return {
    id: '201',
    reportDefinitionId: '101',
    revisionNo: 7,
    status: 'DRAFT',
    versionNo: '7',
    ...overrides
  };
}

function page<T>(items: T[]) {
  return {
    items,
    total: items.length,
    pageNo: 1,
    pageSize: 20,
    totalPages: items.length === 0 ? 0 : 1,
    hasNext: false
  };
}

function successfulValidation() {
  return { successful: true, definitionContentDigest: 'digest', compiledPlanDigest: 'plan', dependencies: [], issues: [], validatedAt: '2026-08-22T00:00:00Z' };
}

function rendererCatalogItem(): ReportRendererCatalogItem {
  return {
    rendererKey: 'operation_summary', contractVersion: 'v1', displayName: '经营日报',
    requiredSlots: [], optionalSlots: [], capabilities: ['SCREEN'], configSchema: {}, defaultConfig: {}
  };
}

function rendererCatalogItemV2(): ReportRendererCatalogItem {
  return {
    ...rendererCatalogItem(),
    contractVersion: 'v2',
    capabilities: ['SCREEN', 'PRINT'],
    configSchema: {
      type: 'object', required: ['density', 'showSlotTitles', 'emptyText', 'tablePageSize'], additionalProperties: false,
      properties: {
        density: { type: 'string', enum: ['COMPACT', 'COMFORTABLE'] },
        showSlotTitles: { type: 'boolean' }, emptyText: { type: 'string' }, tablePageSize: { type: 'integer' }
      }
    },
    defaultConfig: { density: 'COMFORTABLE', showSlotTitles: true, emptyText: '暂无数据', tablePageSize: 20 }
  };
}

function catalogDataset() {
  return {
    datasetId: '10', datasetCode: 'SALES', datasetName: '销售', datasetVersionId: '101', revisionNo: 3,
    contentDigest: 'a'.repeat(64), maximumRows: 100,
    inputParameters: [{ parameterKey: 'report_region', valueType: 'TEXT', required: true }],
    outputFields: [{ fieldKey: 'region', valueType: 'TEXT' }, { fieldKey: 'amount', valueType: 'NUMBER' }]
  };
}

async function chooseSelectOption(user: ReturnType<typeof userEvent.setup>, label: string, option: string) {
  await user.click(await screen.findByRole('combobox', { name: label }));
  const options = await screen.findAllByTitle(option);
  await user.click(options.at(-1)!);
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((nextResolve) => { resolve = nextResolve; });
  return { promise, resolve };
}

function mockSinglePanelLayout(initial = true) {
  const query = '(max-width: 1199px)';
  const matchMedia = window.matchMedia;
  const events = new EventTarget();
  let matches = initial;
  vi.spyOn(window, 'matchMedia').mockImplementation(media => media === query ? {
    ...matchMedia(media),
    matches,
    addEventListener: events.addEventListener.bind(events),
    removeEventListener: events.removeEventListener.bind(events)
  } : matchMedia(media));
  return (next: boolean) => {
    matches = next;
    events.dispatchEvent(new Event('change'));
  };
}

function fakeAdapter(selection: ReportCanvasSelection = { sheetKey: 'summary', range: { startRowIndex: 0, startColumnIndex: 0, endRowIndex: 0, endColumnIndex: 0 } }): SpreadsheetCanvasAdapter & { emit: (event: ReportCanvasEvent) => void; applyHighlights: ReturnType<typeof vi.fn>; setReadOnly: ReturnType<typeof vi.fn> } {
  const listeners = new Set<(event: ReportCanvasEvent) => void>();
  return {
    mount: vi.fn(), applyDocument: vi.fn(), getSelection: () => selection, execute: vi.fn(), dispose: vi.fn(),
    applyHighlights: vi.fn(),
    setReadOnly: vi.fn(),
    subscribe: (listener) => { listeners.add(listener); return () => listeners.delete(listener); },
    emit: (event) => listeners.forEach((listener) => listener(event))
  };
}

export function draftDefinitionWithRevenueAndProfit(): ReportDefinitionPayload {
  return {
    schemaVersion: 1,
    title: '月度销售报表',
    parameters: [],
    datasets: [],
    workbook: {
      sheets: [{
        sheetKey: 'summary',
        title: '汇总',
        cells: [cell('revenue', 3, 1), cell('profit', 3, 3), cell('profit_rate', 3, 5)],
        mergedRanges: [],
        repeatRegions: []
      }]
    },
    resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai',
    locale: 'zh-CN'
  };
}

function emptyLifecycleDefinition(): ReportDefinitionPayload {
  return {
    schemaVersion: 1,
    title: '月度销售报表',
    parameters: [],
    datasets: [],
    workbook: { sheets: [] },
    resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai',
    locale: 'zh-CN'
  };
}

function draftDefinitionWithTableSlot(): ReportDefinitionPayload {
  return {
    ...draftDefinitionWithRevenueAndProfit(),
    resultSlots: [{ slotKey: 'sales_lines', type: 'TABLE', datasetKey: 'sales' }]
  };
}

function draftDefinitionWithTwoSheets(): ReportDefinitionPayload {
  return {
    ...draftDefinitionWithRevenueAndProfit(),
    workbook: {
      sheets: [
        draftDefinitionWithRevenueAndProfit().workbook.sheets[0],
        {
          sheetKey: 'detail',
          title: '明细',
          cells: [{
            ...cell('detail_title', 0, 0),
            position: { sheetKey: 'detail', rowIndex: 0, columnIndex: 0 },
            kind: 'VALUE',
            valueType: 'TEXT',
            literal: { type: 'TEXT', value: '明细' }
          }],
          mergedRanges: [],
          repeatRegions: []
        }
      ]
    }
  };
}

function draftDefinitionWithMergeRangeCells(): ReportDefinitionPayload {
  return {
    ...draftDefinitionWithRevenueAndProfit(),
    workbook: {
      sheets: [{
        sheetKey: 'summary',
        title: '汇总',
        cells: [
          { ...cell('title_left', 0, 0), label: '标题左' },
          { ...cell('title_mid', 0, 1), label: '标题中' },
          { ...cell('title_right', 0, 2), label: '标题右' }
        ],
        mergedRanges: [],
        repeatRegions: []
      }]
    }
  };
}

function draftDefinitionWithRepeatRegion(): ReportDefinitionPayload {
  return {
    ...draftDefinitionWithRevenueAndProfit(),
    datasets: [{
      datasetKey: 'sales',
      datasetVersionId: '101',
      parameterBindings: {},
      selectedFields: ['region', 'amount'],
      orderBy: [],
      uniqueLookupFields: [],
      maximumRows: 100
    }],
    workbook: {
      sheets: [{
        sheetKey: 'summary',
        title: '汇总',
        cells: [
          { ...cell('before_region', 1, 0), label: '区域外' },
          { ...cell('region_left', 2, 0), label: '区域内左' },
          { ...cell('region_right', 2, 1), label: '区域内右' }
        ],
        mergedRanges: [],
        repeatRegions: [{
          regionKey: 'sales_region',
          datasetKey: 'sales',
          rowAlias: 'row',
          itemBand: { startRowIndex: 2, endRowIndex: 2 },
          layout: { startColumnIndex: 0, endColumnIndex: 1 },
          maximumRows: 100,
          overflowPolicy: 'SHIFT_DOWN'
        }]
      }]
    }
  };
}

function draftDefinitionWithMergedHeaderAndRepeatRegion(): ReportDefinitionPayload {
  return {
    ...draftDefinitionWithRevenueAndProfit(),
    datasets: [{
      datasetKey: 'sales',
      datasetVersionId: '101',
      parameterBindings: {},
      selectedFields: ['sale_id'],
      orderBy: [],
      uniqueLookupFields: ['sale_id'],
      maximumRows: 100
    }],
    workbook: {
      sheets: [{
        sheetKey: 'summary',
        title: '汇总',
        cells: [
          { ...cell('title_left', 0, 0), kind: 'LABEL', valueType: 'TEXT', label: '完整特性演示报表' },
          { ...cell('title_right', 0, 2), kind: 'PLACEHOLDER', valueType: 'NULL' },
          { ...cell('sales_region_5_0', 5, 0), kind: 'PLACEHOLDER', valueType: 'NULL' }
        ],
        mergedRanges: [{ startCellKey: 'title_left', endCellKey: 'title_right' }],
        repeatRegions: [{
          regionKey: 'sales_region',
          datasetKey: 'sales',
          rowAlias: 'row',
          itemBand: { startRowIndex: 5, endRowIndex: 5 },
          layout: { startColumnIndex: 0, endColumnIndex: 0 },
          maximumRows: 100,
          overflowPolicy: 'SHIFT_DOWN'
        }]
      }]
    }
  };
}

function draftDefinitionWithFormattedCells(): ReportDefinitionPayload {
  return {
    ...draftDefinitionWithRevenueAndProfit(),
    workbook: {
      sheets: [{
        sheetKey: 'summary',
        title: '汇总',
        cells: [
          {
            ...cell('formatted_source', 1, 1),
            expression: { type: 'LITERAL', value: { type: 'NUMBER', value: 1 } },
            style: {
              numberFormat: '#,##0.00',
              dateFormat: 'yyyy-MM-dd',
              bold: true,
              italic: true,
              horizontalAlignment: 'CENTER',
              verticalAlignment: 'MIDDLE',
              border: 'THICK',
              fill: 'YELLOW',
              visible: true
            }
          },
          {
            ...cell('plain_target', 1, 3),
            kind: 'VALUE',
            literal: { type: 'NUMBER', value: 99 },
            expression: undefined
          }
        ],
        mergedRanges: [],
        repeatRegions: []
      }]
    }
  };
}

function draftDefinitionWithSemanticCells(): ReportDefinitionPayload {
  return {
    ...draftDefinitionWithRevenueAndProfit(),
    parameters: [
      { parameterKey: 'start_date', valueType: 'DATE', required: true },
      { parameterKey: 'end_date', valueType: 'DATE', required: true }
    ],
    workbook: {
      sheets: [{
        sheetKey: 'summary',
        title: '汇总',
        cells: [
          {
            ...cell('title', 0, 0),
            kind: 'VALUE',
            valueType: 'TEXT',
            literal: { type: 'TEXT', value: '月度销售报表' }
          },
          {
            ...cell('period', 1, 1),
            kind: 'FORMULA',
            valueType: 'TEXT',
            expression: {
              type: 'FUNCTION_CALL',
              functionKey: 'CONCAT',
              arguments: [
                { type: 'PARAM_REF', parameterKey: 'start_date' },
                { type: 'PARAM_REF', parameterKey: 'end_date' }
              ]
            }
          }
        ],
        mergedRanges: [],
        repeatRegions: []
      }]
    }
  };
}

function draftDefinitionWithFormulaDependencies(): ReportDefinitionPayload {
  return {
    ...draftDefinitionWithRevenueAndProfit(),
    parameters: [
      { parameterKey: 'region', valueType: 'TEXT', required: false }
    ],
    datasets: [{
      datasetKey: 'sales',
      datasetVersionId: '101',
      parameterBindings: {},
      selectedFields: ['region', 'target'],
      orderBy: [],
      uniqueLookupFields: ['region'],
      maximumRows: 100
    }],
    workbook: {
      sheets: [{
        sheetKey: 'summary',
        title: '汇总',
        cells: [
          {
            ...cell('title', 0, 0),
            label: '标题',
            kind: 'VALUE',
            valueType: 'TEXT',
            literal: { type: 'TEXT', value: '月度销售报表' }
          },
          { ...cell('revenue', 3, 1), label: '收入' },
          { ...cell('profit', 3, 3), label: '利润' },
          {
            ...cell('profit_rate', 3, 5),
            label: '利润率',
            expression: {
              type: 'FUNCTION_CALL',
              functionKey: 'ROUND',
              arguments: [
                {
                  type: 'BINARY',
                  operator: 'DIVIDE',
                  left: { type: 'CELL_REF', cellKey: 'profit' },
                  right: { type: 'CELL_REF', cellKey: 'revenue' }
                },
                { type: 'PARAM_REF', parameterKey: 'region' }
              ]
            }
          }
        ],
        mergedRanges: [],
        repeatRegions: []
      }]
    }
  };
}

function cell(cellKey: string, rowIndex: number, columnIndex: number) {
  return {
    cellKey,
    position: { sheetKey: 'summary', rowIndex, columnIndex },
    kind: 'FORMULA' as const,
    valueType: 'NUMBER' as const,
    style: {
      bold: false,
      italic: false,
      horizontalAlignment: 'LEFT' as const,
      verticalAlignment: 'TOP' as const,
      border: 'NONE' as const,
      fill: 'NONE' as const,
      visible: true
    }
  };
}

function findCell(definition: ReportDefinitionPayload, cellKey: string) {
  return definition.workbook.sheets.flatMap((sheet) => sheet.cells).find((cell) => cell.cellKey === cellKey);
}
