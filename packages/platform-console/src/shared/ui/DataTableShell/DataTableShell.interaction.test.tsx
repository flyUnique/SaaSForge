import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { DetailDrawer } from '../../design/DetailDrawer';
import { DataTableShell } from './DataTableShell';

afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

it('keeps a row-owned drawer mounted during resize, then returns to the same card action', async () => {
  function History() {
    const [open, setOpen] = useState(false);
    return <>
      <button onClick={() => setOpen(true)}>历史</button>
      {open && <DetailDrawer open title="历史版本" onClose={() => setOpen(false)}>
        <input aria-label="原因" />
      </DetailDrawer>}
    </>;
  }
  let width = 1200;
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => new DOMRect(0, 0, width, 400));
  const user = userEvent.setup();
  renderWithDesign(<DataTableShell recordLayout={{ title: 'name' }}
    columns={[{ title: '名称', dataIndex: 'name' }, { title: '操作', key: 'actions', render: () => <History /> }]}
    dataSource={[{ id: '1', name: '甲' }, { id: '2', name: '乙' }]} />);
  const trigger = () => screen.getAllByRole('button', { name: '历史' })[1];
  await user.click(trigger());
  const input = screen.getByLabelText('原因');
  fireEvent.change(input, { target: { value: '切换前' } });
  await act(async () => { width = 390; window.dispatchEvent(new Event('resize')); });
  expect(screen.getByLabelText('原因')).toBe(input);
  expect(input).toHaveValue('切换前');
  await user.click(screen.getAllByRole('button', { name: /关\s*闭/ })[0]);
  expect(await screen.findByRole('button', { name: '切换为表格视图' })).toBeVisible();
  await waitFor(() => expect(trigger()).toHaveFocus());
});

it('releases fixed columns in a narrow container and restores them after widening', async () => {
  let width = 1100;
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => ({ width, height: 400, top: 0, left: 0, bottom: 400, right: width, x: 0, y: 0, toJSON: () => ({}) }));
  const { container } = renderWithDesign(<DataTableShell columns={[{ title: '左侧', dataIndex: 'name', fixed: 'left', width: 190 }, { title: '中间', dataIndex: 'name', width: 220 }, { title: '右侧', dataIndex: 'name', fixed: 'right', width: 190 }]} dataSource={[{ id: '1', name: 'row' }]} />);
  expect(container.querySelector('.ant-table-cell-fix-left')).not.toBeNull();
  await act(async () => { width = 294; window.dispatchEvent(new Event('resize')); });
  await waitFor(() => expect(container.querySelector('.ant-table-cell-fix-left')).toBeNull());
  expect(screen.getAllByText('中间').length).toBeGreaterThan(0);
  await act(async () => { width = 1100; window.dispatchEvent(new Event('resize')); });
  await waitFor(() => expect(container.querySelector('.ant-table-cell-fix-left')).not.toBeNull());
});

it('offers clear filters only for a successfully loaded filtered empty result', () => {
  const clear = vi.fn();
  const data = { columns: [{ title: '名称', dataIndex: 'name' }], dataSource: [], emptyText: '暂无记录', onClearFilters: clear };
  const view = renderWithDesign(<DataTableShell {...data} hasActiveFilters loading />);
  expect(screen.getByRole('status')).toHaveTextContent('正在加载');
  expect(within(screen.getByRole('status')).getByText('正在加载…')).toBeVisible();
  expect(view.container.querySelector('.ant-spin-blur')).toBeNull();
  expect(screen.queryByRole('button', { name: '清除筛选' })).not.toBeInTheDocument();

  view.rerender(<DataTableShell {...data} hasActiveFilters error="加载失败" onRetry={vi.fn()} />);
  expect(screen.getByRole('alert')).toHaveTextContent('加载失败');
  expect(screen.queryByRole('button', { name: '清除筛选' })).not.toBeInTheDocument();

  view.rerender(<DataTableShell {...data} hasActiveFilters />);
  expect(screen.getByText('没有符合筛选条件的记录')).toBeInTheDocument();
  screen.getByRole('button', { name: '清除筛选' }).click();
  expect(clear).toHaveBeenCalledOnce();

  view.rerender(<DataTableShell {...data} />);
  expect(screen.getByText('暂无记录')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '清除筛选' })).not.toBeInTheDocument();
});

it('keeps the existing rows under the busy overlay during a refresh', () => {
  const { container } = renderWithDesign(<DataTableShell title="任务列表" loading
    columns={[{ title: '任务名称', dataIndex: 'name' }]} dataSource={[{ id: '1', name: '导入报表' }]} />);
  expect(screen.getByRole('region', { name: '任务列表' })).toHaveAttribute('aria-busy', 'true');
  expect(screen.getByText('导入报表').closest('.ant-spin-blur')).not.toBeNull();
  expect(screen.queryByText('正在加载…')).toBeNull();
  expect(container.querySelectorAll('.ant-spin-spinning')).toHaveLength(1);
});

it.each(['清除筛选', '重试'])('keeps focus in the correct list when %s disappears, leaving later focus changes alone', async (label) => {
  const user = userEvent.setup();
  const action = vi.fn();
  const props = { columns: [{ title: '名称', dataIndex: 'name' }], dataSource: [] };
  const state = label === '重试' ? { error: '加载失败', onRetry: action } : { hasActiveFilters: true, onClearFilters: action };
  const lists = (loading: boolean) => <>
    <input aria-label="搜索" />
    <DataTableShell {...props} {...state} title="运行计划" />
    <DataTableShell {...props} {...(!loading && state)} title="触发记录" loading={loading} />
  </>;
  const view = renderWithDesign(lists(false));
  const results = screen.getByRole('region', { name: '触发记录' });
  within(results).getByRole('button', { name: label }).focus();
  await user.keyboard('{Enter}');
  expect(action).toHaveBeenCalledOnce();
  view.rerender(lists(true));
  expect(results).toHaveFocus();
  const search = screen.getByLabelText('搜索');
  search.focus();
  view.rerender(lists(false));
  expect(search).toHaveFocus();
});

it('supports horizontal keyboard scrolling for narrow tables without row actions', async () => {
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => ({ width: 290 } as DOMRect));
  const { container } = renderWithDesign(<DataTableShell title="操作记录"
    columns={[{ title: '记录', dataIndex: 'name' }]} dataSource={[]} scrollX={780} />);
  const scroller = container.querySelector<HTMLElement>('.ant-table-content')!;
  const group = await screen.findByRole('group', { name: /左右方向键/ });
  group.focus();
  expect(group).toHaveFocus();
  act(() => { group.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true })); });
  expect(scroller.scrollLeft).toBeGreaterThan(0);
  act(() => { group.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', bubbles: true })); });
  expect(scroller.scrollLeft).toBe(0);
});

it('remeasures the scroll target after loading and removes its tab stop when the data fits', () => {
  let resizeTable!: () => void;
  vi.stubGlobal('ResizeObserver', class {
    constructor(private readonly callback: () => void) {}
    observe(target: Element) {
      if (target.matches('.ant-table-content table')) resizeTable = this.callback;
    }
    unobserve() {}
    disconnect() {}
  });
  vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(396);
  const size = vi.spyOn(HTMLElement.prototype, 'scrollWidth', 'get').mockReturnValue(396);
  const table = (loading: boolean) => <DataTableShell loading={loading} columns={[{ title: '账号', dataIndex: 'id' }]}
    dataSource={loading ? [] : [{ id: 'one' }]} />;
  const view = renderWithDesign(table(true));
  const viewport = () => view.container.querySelector('.ant-table-content');
  expect(viewport()).not.toHaveAttribute('tabindex');
  size.mockReturnValue(428);
  view.rerender(table(false));
  expect(viewport()).toHaveAttribute('tabindex', '0');
  size.mockReturnValue(396);
  resizeTable();
  expect(viewport()).not.toHaveAttribute('tabindex');
  size.mockReturnValue(428);
  resizeTable();
  expect(viewport()).toHaveAttribute('tabindex', '0');
  size.mockReturnValue(396);
  view.rerender(table(true));
  expect(viewport()).not.toHaveAttribute('tabindex');
  expect(viewport()).not.toHaveAttribute('aria-label');
});

it('places keyboard focus directly on a wide overflowing viewport, including empty results', async () => {
  vi.spyOn(HTMLElement.prototype, 'scrollWidth', 'get').mockReturnValue(1500);
  vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(1100);
  const view = renderWithDesign(<DataTableShell title="操作记录" columns={[{ title: '记录', dataIndex: 'name' }]} dataSource={[]} scrollX={1500} />);
  const viewport = view.container.querySelector('.ant-table-content');
  expect(viewport).toHaveAttribute('tabindex', '0');
  expect(viewport).toHaveAccessibleName(/左右方向键/);
});

it('moves from the selected page size even if positioning has fired but has not painted yet', () => {
  vi.useFakeTimers();
  try {
    const onChange = vi.fn();
    renderWithDesign(<DataTableShell
      columns={[{ title: '名称', dataIndex: 'name' }]}
      dataSource={[{ id: '1', name: '信息核对' }]}
      pagination={{ pageNo: 1, pageSize: 50, total: 125, onChange }}
    />);
    const field = screen.getByRole('combobox');
    act(() => field.focus());
    fireEvent.keyDown(field, { key: 'ArrowDown', which: 40, keyCode: 40 });
    act(() => {
      // The next key can arrive after the deferred scroll but before React commits its highlight.
      vi.advanceTimersByTime(1);
      fireEvent.keyDown(field, { key: 'ArrowUp', which: 38, keyCode: 38 });
    });
    fireEvent.keyDown(field, { key: 'Enter', which: 13, keyCode: 13 });
    expect(onChange).toHaveBeenCalledTimes(1);
    expect(onChange).toHaveBeenCalledWith(1, 20);
  } finally {
    vi.useRealTimers();
  }
});
