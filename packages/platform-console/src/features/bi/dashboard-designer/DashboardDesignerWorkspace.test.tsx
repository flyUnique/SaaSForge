import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { BiDashboardVersion } from '../../../entities/bi/dashboardTypes';
import * as biApi from '../../../shared/api/biApi';
import { DashboardDesigner } from './DashboardDesigner';

const version: BiDashboardVersion = {
  versionId: 'dashboard-version', dashboardId: 'dashboard', revisionNo: 1, status: 'DRAFT',
  title: '运营看板', gridColumns: 12, rowHeight: 32, gridGap: 8,
  renderer: { rendererType: 'GRID', rendererConfig: {} },
  widgets: [
    { widgetKey: 'orders', chartVersionId: 'chart-1', x: 0, y: 0, w: 4, h: 3, titleOverride: '订单趋势' },
    { widgetKey: 'revenue', chartVersionId: 'chart-2', x: 4, y: 0, w: 4, h: 3, titleOverride: '收入趋势' }
  ],
  filters: [], filterBindings: [], versionNo: '3'
};

describe('DashboardDesigner workspace', () => {
  beforeEach(() => {
    vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
    vi.spyOn(biApi, 'listCharts').mockResolvedValue({
      items: [
        { chartId: 'chart-1', code: 'orders', name: '订单', currentPublishedVersionId: 'chart-1', enabled: true, versionNo: '1' },
        { chartId: 'chart-2', code: 'revenue', name: '收入', currentPublishedVersionId: 'chart-2', enabled: true, versionNo: '1' }
      ], pageNo: 1, pageSize: 50, total: 2, totalPages: 1, hasNext: false
    });
    vi.spyOn(biApi, 'getDashboardVersion').mockResolvedValue(version);
    vi.spyOn(biApi, 'updateDashboardMetadata').mockResolvedValue(undefined);
    vi.spyOn(biApi, 'getDashboard').mockResolvedValue({
      dashboardId: 'dashboard', code: 'operations', name: '运营看板', enabled: false,
      isDefault: false, displayOrder: 0, versionNo: '3'
    });
  });
  afterEach(() => { cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

  it('loads another chart page, preserves a pinned chart and rejects late search replies', async () => {
    const user = userEvent.setup();
    const chart = { chartId: 'c1', code: 'orders', name: '已绑定', currentPublishedVersionId: 'chart-1', enabled: true, versionNo: '1' };
    const page = { items: [chart], pageNo: 1, pageSize: 50, total: 1, totalPages: 1, hasNext: false };
    let reply!: (value: typeof page) => void;
    vi.mocked(biApi.listCharts).mockImplementation(async query => {
      if (query.keyword === '旧') return await new Promise(resolve => { reply = resolve; });
      if (query.keyword) return { ...page, items: [{ ...chart, name: '新结果' }] };
      if (query.pageNo === 2) return { ...page, pageNo: 2, total: 51, totalPages: 2 };
      return { ...page, items: [], total: 51, totalPages: 2, hasNext: true };
    });
    vi.spyOn(biApi, 'getChartVersion').mockImplementation(async id => ({
      versionId: id, chartId: 'c1', datasetVersionId: '1', chartType: 'BAR', status: 'PUBLISHED', versionNo: '1', revisionNo: 1, dimensions: [], metrics: []
    }));
    vi.spyOn(biApi, 'getChart').mockResolvedValue(chart);
    render(<DashboardDesigner embedded versionId="dashboard-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('运营看板');
    await waitFor(() => expect(biApi.getChartVersion).toHaveBeenCalledWith('chart-1'));
    await user.click(screen.getByRole('button', { name: '加载更多图表' }));
    await waitFor(() => expect(biApi.listCharts).toHaveBeenLastCalledWith(expect.objectContaining({ pageNo: 2, versionStatus: 'PUBLISHED' })));
    const input = screen.getByRole('combobox', { name: 'Chart' });
    await user.type(input, '旧');
    await waitFor(() => expect(reply).toBeDefined());
    await user.clear(input);
    await user.type(input, '新');
    expect(await screen.findByText('新结果 (orders)', { selector: '.ant-select-item-option-content' })).toBeVisible();
    await act(async () => reply({ ...page, items: [{ ...chart, name: '过期结果' }] }));
    expect(screen.queryByText('过期结果 (orders)')).not.toBeInTheDocument();
  });

  it('retains failed Dashboard writes and serializes save and publish using the domain version', async () => {

    const update = vi.spyOn(biApi, 'updateDashboardDraft').mockRejectedValueOnce(new Error('保存失败：连接中断'));
    let rejectPublish!: (error: Error) => void;
    const publish = vi.spyOn(biApi, 'publishDashboardVersion').mockImplementation(() => new Promise<BiDashboardVersion>((_, reject) => { rejectPublish = reject; }));
    render(<DashboardDesigner embedded versionId="dashboard-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('运营看板');

    fireEvent.change(screen.getByLabelText('Widget 标题'), { target: { value: '新订单标题' } });
    fireEvent.change(screen.getByLabelText('Dashboard 名称'), { target: { value: '保留新名称' } });
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('保存失败');
    expect(screen.getByLabelText('Dashboard 名称')).toHaveValue('保留新名称');
    expect(update).toHaveBeenCalledWith('dashboard-version', expect.objectContaining({ expectedVersionNo: '3' }));
    const button = screen.getByRole('button', { name: '发布' });
    expect(button).toBeDisabled();
    fireEvent.click(button);
    expect(publish).not.toHaveBeenCalled();
    update.mockResolvedValueOnce({ ...version, versionNo: '4', validation: { valid: true, contentDigest: 'digest', issues: [], validatedAt: '2026-11-14T02:00:00Z' } });
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(button).toBeEnabled());
    act(() => { fireEvent.click(button); fireEvent.click(button); fireEvent.click(screen.getByRole('button', { name: '保存草稿' })); });
    await waitFor(() => expect(publish).toHaveBeenCalledOnce());
    expect(update).toHaveBeenCalledTimes(2);
    expect(screen.getByLabelText('Dashboard 名称')).toBeDisabled();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
    expect(publish).toHaveBeenCalledWith('dashboard-version', { expectedVersionNo: '4', expectedDashboardVersionNo: '4' });
    await act(async () => rejectPublish(new Error('发布失败：版本冲突')));
    expect(screen.getByRole('alert')).toHaveTextContent('发布失败');
    expect(screen.getByLabelText('Dashboard 名称')).toHaveValue('保留新名称');
  });

  it('shows the canvas, widget inspector and validation together without saving', async () => {
    const update = vi.spyOn(biApi, 'updateDashboardDraft');
    const user = userEvent.setup();
    render(<DashboardDesigner embedded versionId="dashboard-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('运营看板');
    expect(screen.getByText('12 列画布')).toBeVisible();
    expect(screen.getByLabelText('Dashboard 名称')).toBeVisible();
    expect(screen.getByText('尚未校验')).toBeVisible();
    expect(screen.queryByRole('navigation', { name: /步骤/ })).not.toBeInTheDocument();
    const revenueWidget = await screen.findByRole('button', { name: /收入趋势/ });
    expect(revenueWidget).toBeVisible();
    await user.click(revenueWidget);
    await waitFor(() => {
      expect(screen.getByLabelText('Widget key')).toHaveValue('revenue');
      expect(screen.getByRole('button', { name: /收入趋势/ })).toHaveClass('is-selected');
    });
    expect(update).not.toHaveBeenCalled();
  });

  it('retains the draft preview on failure and switches to the confirmed layout after publishing', async () => {
    const validation = { contentDigest: 'digest', issues: [], validatedAt: '2026-11-14T02:00:00Z', valid: true };
    vi.mocked(biApi.getDashboardVersion).mockResolvedValue({ ...version, validation });
    vi.spyOn(biApi, 'previewDashboardVersion').mockResolvedValue({ definition: version, validation });
    const published: BiDashboardVersion = {
      ...version, status: 'PUBLISHED', versionNo: '4', validation,
      widgets: [{ ...version.widgets[0], titleOverride: '已发布订单趋势' }]
    };
    vi.spyOn(biApi, 'publishDashboardVersion')
      .mockRejectedValueOnce(new Error('发布暂不可用'))
      .mockResolvedValueOnce(published);
    render(<DashboardDesigner embedded versionId="dashboard-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('运营看板');
    fireEvent.click(screen.getByRole('button', { name: '预览' }));
    const preview = await screen.findByTestId('dashboard-preview');
    const publish = screen.getByRole('button', { name: '发布' });
    fireEvent.click(publish);
    expect(await screen.findByText('发布失败，草稿已保留。发布暂不可用')).toHaveFocus();
    expect(screen.getByText(/草稿结构预览/)).toBeVisible();
    expect(preview).toHaveTextContent('收入趋势');
    fireEvent.click(publish);
    expect(await screen.findByText(/已发布结构预览/)).toBeVisible();
    expect(screen.getByText('版本 1 已发布 · 版本定义只读')).toHaveFocus();
    expect(screen.getByText('选择组件查看配置')).toBeVisible();
    expect(screen.queryByText('拖拽或调整尺寸后保存草稿')).not.toBeInTheDocument();
    expect(preview).toHaveTextContent('已发布订单趋势');
    expect(preview).not.toHaveTextContent('收入趋势');
    expect(screen.queryByText(/已保存的草稿布局/)).not.toBeInTheDocument();
    expect(publish).toBeDisabled();
  });

  it('shows preview success outside the designer while keeping the preview and diagnostics in place', async () => {
    const validation = { contentDigest: 'preview-digest', issues: [], validatedAt: '2026-11-14T02:00:00Z' };
    type PreviewResult = Awaited<ReturnType<typeof biApi.previewDashboardVersion>>;
    let finish!: (result: PreviewResult) => void;
    const preview = vi.spyOn(biApi, 'previewDashboardVersion')
      .mockImplementationOnce(() => new Promise<PreviewResult>(resolve => { finish = resolve; }))
      .mockResolvedValueOnce({ definition: version, validation: { ...validation, valid: false } });
    const { container } = render(<DashboardDesigner embedded versionId="dashboard-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('运营看板');
    fireEvent.click(screen.getByRole('button', { name: '预览' }));
    await waitFor(() => expect(preview).toHaveBeenCalledOnce());
    expect(screen.getByLabelText('Widget 标题')).toBeDisabled();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '预览' })).toBeDisabled();
    await act(async () => finish({ definition: version, validation: { ...validation, valid: true } }));
    expect(await screen.findByTestId('dashboard-preview')).toBeVisible();
    expect(screen.getByRole('heading', { name: '看板预览' })).toHaveFocus();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    expect(await screen.findByText('预览通过，已生成下方看板预览')).toBeVisible();
    expect(within(container).queryByText('预览通过，已生成下方看板预览')).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '预览' }));
    expect(await within(container).findByText('预览完成，存在校验问题')).toBeVisible();
    expect(preview).toHaveBeenCalledTimes(2);
    fireEvent.change(screen.getByLabelText('Widget 标题'), { target: { value: '调整标题' } });
    expect(screen.queryByTestId('dashboard-preview')).not.toBeInTheDocument();
    expect(screen.queryByText('预览完成，存在校验问题')).not.toBeInTheDocument();
  });

  it('keeps a new widget separate from the selected one and commits it only once after a successful lookup', async () => {
    const user = userEvent.setup();
    let finish!: () => void;
    const lookup = vi.spyOn(biApi, 'getChartVersion')
      .mockRejectedValueOnce(new Error('图表暂不可用'))
      .mockImplementationOnce(id => new Promise(resolve => {
        finish = () => resolve({
          versionId: id, chartId: 'chart-2', datasetVersionId: '1', chartType: 'BAR', status: 'PUBLISHED',
          versionNo: '1', revisionNo: 1, dimensions: [], metrics: []
        });
      }));
    const save = vi.spyOn(biApi, 'updateDashboardDraft').mockResolvedValue({ ...version, versionNo: '4' });
    render(<DashboardDesigner embedded versionId="dashboard-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('运营看板');
    const key = screen.getByLabelText('Widget key');
    const button = (name: string) => screen.getByRole('button', { name });
    await user.click(button('添加 Widget'));
    expect(key).toHaveValue('');
    expect(button('保存草稿')).toBeDisabled();
    await user.click(button('确认添加'));
    expect(lookup).not.toHaveBeenCalled();
    await user.click(button('取消添加'));
    expect(key).toHaveValue('orders');
    expect(button('校验')).toBeEnabled();

    await user.click(button('添加 Widget'));
    fireEvent.change(key, { target: { value: 'monthly' } });
    await user.click(screen.getByRole('combobox', { name: 'Chart' }));
    await user.click(await screen.findByText('收入 (revenue)', { selector: '.ant-select-item-option-content' }));
    await user.click(button('确认添加'));
    expect(await screen.findByRole('alert')).toHaveTextContent('图表暂不可用');
    expect(key).toHaveValue('monthly');
    await user.click(button('确认添加'));
    expect(button('确认添加')).toBeDisabled();
    expect(button('取消添加')).toBeDisabled();
    await act(async () => finish());
    expect(button('校验')).toBeDisabled();
    await user.click(button('保存草稿'));
    await waitFor(() => expect(save).toHaveBeenCalledWith(version.versionId, expect.objectContaining({
      widgets: [
        expect.objectContaining({ widgetKey: 'orders', chartVersionId: 'chart-1' }),
        expect.objectContaining({ widgetKey: 'revenue', chartVersionId: 'chart-2' }),
        expect.objectContaining({ widgetKey: 'monthly', chartVersionId: 'chart-2' })
      ]
    })));
    expect(lookup).toHaveBeenCalledTimes(2);
  });

  it('shows invalid capacity alongside the canvas and blocks publish', async () => {
    vi.spyOn(biApi, 'getDashboardVersion').mockResolvedValue({ ...version, widgets: [] });
    render(<DashboardDesigner embedded versionId="dashboard-version" permissions={{ canRead: true, canWrite: true, canPublish: true }} />);
    await screen.findByDisplayValue('运营看板');
    expect(screen.getByText('请添加至少一个 Widget。')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
  });
});
