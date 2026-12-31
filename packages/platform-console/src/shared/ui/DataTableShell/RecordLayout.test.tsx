import { act, fireEvent, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Button } from 'antd';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { DetailDrawer } from '../../design/DetailDrawer';
import { DataTableShell, type DataTableShellProps } from './DataTableShell';

const page = vi.fn();
const open = vi.fn();
const first = { id: '9007199254740993', task: '周报导出', status: 'PAUSED', note: '待复核', privateValue: 'never-render-this' };
type Row = typeof first;
function props(): DataTableShellProps<Row> {
  return {
    ariaLabel: '任务记录',
    dataSource: [first, { ...first, id: '9007199254740994', task: '月报导出' }],
    columns: [
      { title: '编号', dataIndex: 'id' },
      { title: '任务', dataIndex: 'task', fixed: 'left' },
      { title: '当前状态', dataIndex: 'status', render: (value: string) => value === 'PAUSED' ? '暂停' : '运行中' },
      { title: '备注', dataIndex: 'note' },
      { title: '敏感摘要', dataIndex: 'privateValue', render: () => null },
      { title: '操作', key: 'actions', fixed: 'right',
        render: (_, row) => <Button aria-label={`查看 ${row.task}`} onClick={() => open(row.id)}>查看</Button> }
    ],
    recordLayout: { title: 'task', status: 'status', fields: ['id'] },
    pagination: { pageNo: 1, pageSize: 2, total: 5, onChange: page }
  };
}
function containerWidth(initial: number) {
  let width = initial;
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => ({ width } as DOMRect));
  return (value: number) => act(() => {
    width = value;
    window.dispatchEvent(new Event('resize'));
  });
}
afterEach(() => { vi.restoreAllMocks(); vi.clearAllMocks(); });

it('keeps the exact authorized renderer and identity for each record, including fields behind disclosure', async () => {
  const user = userEvent.setup();
  containerWidth(334);
  renderWithDesign(<DataTableShell {...props()} />);
  const [row, other] = await screen.findAllByRole('article');
  expect(within(row).getByText('周报导出')).toBeVisible();
  expect(within(row).getByText(first.id)).toBeVisible();
  expect(within(row).getByText('暂停')).toBeVisible();
  expect(screen.queryByText('PAUSED')).toBeNull();
  expect(screen.queryByText('never-render-this')).toBeNull();
  await user.click(within(row).getByRole('button', { name: /更多字段/ }));
  expect(within(row).getByText('待复核')).toBeVisible();
  expect(within(other).queryByText('待复核')).toBeNull();
  await user.click(within(other).getByRole('button', { name: '查看 月报导出' }));
  expect(open).toHaveBeenCalledWith('9007199254740994');
  expect(page).not.toHaveBeenCalled();
});

it('offers a local full table for comparison without a second request or duplicated actions', async () => {
  const user = userEvent.setup();
  const resize = containerWidth(330);
  const { container } = renderWithDesign(<DataTableShell {...props()} />);
  const trigger = await screen.findByRole('button', { name: '切换为表格视图' });
  await user.click(trigger);
  expect(screen.queryByRole('article')).toBeNull();
  expect(screen.getByRole('columnheader', { name: '备注' })).toBeVisible();
  expect(screen.getByRole('button', { name: '切换为卡片视图' })).toHaveFocus();
  expect(container.querySelector('.ant-table-cell-fix-left')).toBeNull();
  await user.click(trigger);
  expect(screen.getAllByRole('article')).toHaveLength(2);
  resize(1200);
  expect(container.querySelector('.ant-table-cell-fix-left')).not.toBeNull();
  expect(screen.queryByRole('button', { name: '切换为表格视图' })).toBeNull();
  expect(screen.getAllByRole('button', { name: '查看 周报导出' })).toHaveLength(1);
  expect(page).not.toHaveBeenCalled();
});

it('keeps a focused row action across container changes without taking focus back after blur', async () => {
  const resize = containerWidth(1250);
  renderWithDesign(<DataTableShell {...props()} />);
  const action = () => screen.getByRole('button', { name: '查看 月报导出' });
  action().focus();
  resize(350);
  expect(action()).toHaveFocus();
  resize(1250);
  expect(action()).toHaveFocus();
  action().blur();
  await act(async () => { await Promise.resolve(); });
  resize(350);
  expect(document.body).toHaveFocus();
});

it('avoids inert toggles and keeps distinct loading, empty, error and table-only cases', async () => {
  containerWidth(320);
  const initial = props();
  const view = renderWithDesign(<DataTableShell {...initial} loading dataSource={[]} />);
  expect(screen.getByRole('status')).toHaveTextContent('正在加载');
  expect(screen.queryByRole('button', { name: /视图/ })).toBeNull();
  view.rerender(<DataTableShell {...initial} error="读取失败" />);
  expect(screen.getByRole('alert')).toHaveTextContent('读取失败');
  expect(screen.queryByText('暂无数据')).toBeNull();
  view.rerender(<DataTableShell {...initial} dataSource={[]} />);
  expect(screen.getByText('暂无数据')).toBeVisible();
  view.rerender(<DataTableShell {...initial} recordLayout={{ title: 'removed-column' }} />);
  expect(screen.getByRole('columnheader', { name: '任务' })).toBeVisible();
  expect(screen.queryByRole('article')).toBeNull();
});

it('fits tall pairs in a measured laptop table, preserving masked cells, actions and the original full table', async () => {
  const user = userEvent.setup();
  const resize = containerWidth(1030);
  const base = props();
  renderWithDesign(<DataTableShell {...base} scrollX={1550}
    recordLayout={{ title: 'task', status: 'status', groups: [['task', 'id'], ['status', 'privateValue']] }} />);
  expect(screen.getAllByRole('columnheader').map(header => header.textContent)).toEqual(['任务', '当前状态', '备注', '操作']);
  expect(screen.getByText(first.id)).toBeVisible();
  expect(screen.getAllByText('暂停')).toHaveLength(2);
  expect(screen.getAllByText('待复核')).toHaveLength(2);
  expect(screen.queryByText(first.privateValue)).toBeNull();
  const expand = screen.getByRole('button', { name: '展开全部列' });
  await user.click(expand);
  expect(screen.getAllByRole('columnheader')).toHaveLength(6);
  expect(screen.getByRole('button', { name: '合并关联列' })).toHaveFocus();
  await user.click(expand);
  await user.click(screen.getByRole('button', { name: '查看 周报导出' }));
  expect(open).toHaveBeenCalledWith(first.id);
  resize(1780);
  expect(screen.getAllByRole('columnheader')).toHaveLength(6);
  expect(screen.queryByRole('button', { name: '展开全部列' })).toBeNull();
  resize(370);
  expect(screen.getAllByRole('article')).toHaveLength(2);
  expect(page).not.toHaveBeenCalled();
});

it('keeps sorted columns in their original table and skips missing or hidden fields', async () => {
  const original = props();
  containerWidth(1010);
  const input = { ...original, scrollX: 1350, recordLayout: { title: 'task', groups: [['id', 'task', 'missing', 'privateValue']] } };
  const columns = original.columns.map(column => column.title === '敏感摘要' ? { ...column, hidden: true } : column);
  const view = renderWithDesign(<DataTableShell {...input} columns={columns} />);
  expect(screen.getByRole('button', { name: '展开全部列' })).toBeVisible();
  expect(screen.queryByText('敏感摘要')).toBeNull();
  view.rerender(<DataTableShell {...input} columns={columns.map(column =>
    column.title === '任务' ? { ...column, sorter: true } : column)} />);
  expect(screen.queryByRole('button', { name: '展开全部列' })).toBeNull();
  expect(screen.getByRole('columnheader', { name: /编号/ })).toBeVisible();
});

it('keeps phone and laptop choices independent across rotation and sidebar changes', async () => {
  const user = userEvent.setup();
  const resize = containerWidth(350);
  renderWithDesign(<DataTableShell {...props()} scrollX={1550}
    recordLayout={{ title: 'task', groups: [['task', 'id']] }} />);
  await user.click(screen.getByRole('button', { name: '切换为表格视图' }));
  resize(1024);
  await user.click(screen.getByRole('button', { name: '展开全部列' }));
  resize(350);
  await user.click(screen.getByRole('button', { name: '切换为卡片视图' }));
  resize(1024);
  expect(screen.getByRole('button', { name: '合并关联列' })).toBeVisible();
  resize(350);
  expect(screen.getByRole('button', { name: '切换为表格视图' })).toBeVisible();
  expect(page).not.toHaveBeenCalled();
});

for (const moved of [false, true]) {
  it(`reveals the first record on pointer resize only while the pager owns focus (moved: ${moved})`, async () => {
    const user = userEvent.setup();
    const content = (pageSize: number, loading = false) => <>
      <input aria-label="搜索任务" />
      <DataTableShell {...props()} loading={loading} pagination={{ pageNo: 1, total: 300, pageSize, onChange: page }} />
    </>;
    const view = renderWithDesign(content(20));
    const region = screen.getByRole('region', { name: '任务记录' });
    const table = region.querySelector<HTMLElement>('.responsive-table')!;
    const size = within(region).getByRole('combobox');
    await user.click(size);
    const fifty = await screen.findByText(/^50\s*\//);
    expect(size).toHaveFocus();
    vi.spyOn(table, 'getBoundingClientRect').mockReturnValue({ top: -600, width: 340, left: 0 } as DOMRect);
    table.scrollIntoView = vi.fn();
    fireEvent.pointerDown(fifty);
    view.rerender(content(50, true));
    expect(table.scrollIntoView).not.toHaveBeenCalled();
    const search = screen.getByRole('textbox', { name: '搜索任务' });
    if (moved) search.focus();
    view.rerender(content(50));
    expect(moved ? search : region).toHaveFocus();
    expect(table.scrollIntoView).toHaveBeenCalledTimes(moved ? 0 : 1);
  });
}

it('restores the page size selector across server paging unless the user moved on', async () => {
  const user = userEvent.setup();
  const content = (pageSize: number, loading = false) => <>
    <input aria-label="搜索任务" />
    <DataTableShell {...props()} loading={loading}
      pagination={loading ? undefined : { pageNo: 1, total: 300, pageSize, onChange: page }} />
  </>;
  const view = renderWithDesign(content(10));
  const table = screen.getByRole('region', { name: '任务记录' }).querySelector('.responsive-table');
  const size = () => screen.getByRole('combobox');
  const changeSize = (down: boolean) => {
    fireEvent.keyDown(size(), { key: 'ArrowDown', keyCode: 40 });
    fireEvent.keyDown(size(), down ? { key: 'ArrowDown', keyCode: 40 } : { key: 'ArrowUp', keyCode: 38 });
    fireEvent.keyDown(size(), { key: 'Enter', keyCode: 13 });
  };
  size().focus();
  changeSize(true);
  expect(page).toHaveBeenCalledWith(1, 20);
  view.rerender(content(10, true));
  expect(table).toHaveFocus();
  view.rerender(content(20));
  expect(size()).toHaveFocus();

  changeSize(false);
  expect(page).toHaveBeenLastCalledWith(1, 10);
  view.rerender(content(10, true));
  const search = screen.getByRole('textbox', { name: '搜索任务' });
  await user.type(search, '下一个任务');
  view.rerender(content(10));
  expect(search).toHaveFocus();
  expect(search).toHaveValue('下一个任务');
});

it('restores an unmounted pager after Enter without stealing focus from a new input', async () => {
  const user = userEvent.setup();
  containerWidth(350);
  const initial = props();
  const content = (pageNo: number, loading = false) => (
    <>
      <input aria-label="搜索任务" />
      <DataTableShell {...initial} loading={loading} dataSource={loading ? [] : initial.dataSource}
        pagination={{ pageNo, total: loading ? 0 : 5, pageSize: 2, onChange: page }} />
    </>
  );
  const view = renderWithDesign(content(1));
  screen.getByTitle('2').focus();
  await user.keyboard('{Enter}');
  view.rerender(content(2, true));
  expect(screen.queryByTitle('2')).toBeNull();
  view.rerender(content(2));
  expect(screen.getByTitle('2')).toHaveFocus();

  screen.getByTitle('3').focus();
  await user.keyboard('{Enter}');
  view.rerender(content(3, true));
  const search = screen.getByRole('textbox', { name: '搜索任务' });
  await user.type(search, '新的任务');
  view.rerender(content(3));
  expect(search).toHaveFocus();
  expect(search).toHaveValue('新的任务');
});

it('supports direct page entry on long lists, preserving focus after an async page change', async () => {
  const user = userEvent.setup();
  containerWidth(294);
  const initial = props();
  const content = (pageNo: number, loading = false) => (
    <DataTableShell {...initial} loading={loading} dataSource={loading ? [] : initial.dataSource}
      pagination={{ pageNo, total: loading ? 0 : 2147, pageSize: 20, onChange: page }} />
  );
  const view = renderWithDesign(content(1));
  const jump = screen.getByRole('textbox');
  await user.type(jump, '87');
  // rc-pagination submits on keyup and checks the legacy numeric enter code.
  fireEvent.keyDown(jump, { key: 'Enter', keyCode: 13 });
  fireEvent.keyUp(jump, { key: 'Enter', keyCode: 13 });
  expect(page).toHaveBeenCalledOnce();
  expect(page).toHaveBeenCalledWith(87, 20);
  view.rerender(content(87, true));
  view.rerender(content(87));
  expect(screen.getByTitle('87')).toHaveFocus();
});

it('drops only redundant single-page controls when a narrow view already includes the count', async () => {
  const resize = containerWidth(340);
  const { container } = renderWithDesign(
    <DataTableShell {...props()} pagination={{ pageNo: 1, total: 2, pageSize: 20, onChange: page }} />
  );
  expect(screen.getByText('共 2 条')).toBeVisible();
  expect(container.querySelector('.ant-pagination')).toBeNull();
  resize(1240);
  expect(container.querySelector('.ant-pagination')).not.toBeNull();
});

it('provides a keyboard shortcut to the active page and back to the list', async () => {
  const user = userEvent.setup();
  containerWidth(340);
  renderWithDesign(<DataTableShell {...props()} />);
  const skip = screen.getByRole('button', { name: '跳到分页' });
  skip.focus();
  await user.keyboard('{Enter}');
  expect(screen.getByTitle('1')).toHaveFocus();
  screen.getByRole('button', { name: '返回本页开头' }).focus();
  await user.keyboard('{Enter}');
  expect(skip).toHaveFocus();
  expect(page).not.toHaveBeenCalled();
});

it('keeps keyboard paging within a drawer while the server replaces the page controls', async () => {
  const user = userEvent.setup();
  containerWidth(350);
  const initial = props();
  const content = (pageNo: number, loading = false) => (
    <DetailDrawer title="任务详情" open onClose={vi.fn()}>
      <DataTableShell {...initial} loading={loading} dataSource={loading ? [] : initial.dataSource}
        pagination={loading ? undefined : { pageNo, total: 5, pageSize: 2, onChange: page }} />
    </DetailDrawer>
  );
  const view = renderWithDesign(content(1));
  const target = await screen.findByTitle('2');
  target.focus();
  await user.keyboard('{Enter}');
  view.rerender(content(2, true));
  await act(async () => { await Promise.resolve(); });
  expect(screen.queryByTitle('2')).toBeNull();
  expect(screen.getByRole('region', { name: '任务记录' }).contains(document.activeElement)).toBe(true);
  view.rerender(content(2));
  expect(screen.getByTitle('2')).toHaveFocus();
});
