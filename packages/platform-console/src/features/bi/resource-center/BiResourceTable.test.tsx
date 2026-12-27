import { MemoryRouter, useLocation } from 'react-router-dom';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { BiResourceListQuery } from '../../../entities/bi/commonTypes';
import type { PageResult } from '../../../shared/api/pageTypes';
import { BiResourceTable } from './BiResourceTable';

type Row = { id: string; name: string };
const page = (items: Row[]): PageResult<Row> => ({
  items, total: items.length, pageNo: 1, pageSize: 20, totalPages: items.length ? 1 : 0, hasNext: false
});
const columns = [{ title: '名称', dataIndex: 'name' }];

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (error: Error) => void;
  const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej; });
  return { promise, resolve, reject };
}

describe('BiResourceTable', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); });

  it('opens version selection with keyboard and applies the selected filter', async () => {
    const user = userEvent.setup();
    const loadResources = vi.fn().mockResolvedValue(page([]));
    render(<BiResourceTable<Row> title="数据集" rowKey="id" columns={columns} loadResources={loadResources} />);
    await screen.findByText('暂无数据集定义');
    const selector = screen.getByRole('combobox', { name: '版本记录' });
    await user.click(selector);
    expect(selector).toHaveAttribute('aria-expanded', 'true');
    fireEvent.keyDown(selector, { key: 'ArrowDown', keyCode: 40, which: 40 });
    fireEvent.keyDown(selector, { key: 'Enter', keyCode: 13, which: 13 });
    await user.click(screen.getByRole('button', { name: '查询' }));
    await waitFor(() => expect(loadResources).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20, versionStatus: 'DRAFT' }));
    await user.click(screen.getByRole('button', { name: '重置' }));
    await waitFor(() => expect(loadResources).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 }));
  });

  it('filters withdrawn native versions explicitly', async () => {
    const user = userEvent.setup();
    const loadResources = vi.fn().mockResolvedValue(page([]));
    render(<BiResourceTable<Row> title="数据集" rowKey="id" columns={columns} loadResources={loadResources} />);
    await screen.findByText('暂无数据集定义');
    await user.click(screen.getByRole('combobox', { name: '版本记录' }));
    await user.click(await screen.findByText('有撤销版本'));
    await user.click(screen.getByRole('button', { name: '查询' }));
    await waitFor(() => expect(loadResources).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20, versionStatus: 'WITHDRAWN' }));
  });

  it('shows a single creation state before filtering and a clear action after zero matches', async () => {
    const user = userEvent.setup();
    const loadResources = vi.fn().mockResolvedValue(page([]));
    render(<BiResourceTable<Row> title="数据集" rowKey="id" columns={columns} loadResources={loadResources}
      createAction={<button type="button">新增数据集</button>} />);

    expect(await screen.findByText('暂无数据集定义')).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: '新增数据集' })).toHaveLength(1);

    await user.type(screen.getByPlaceholderText('编码 / 名称'), 'missing');
    await user.click(screen.getByRole('button', { name: '查询' }));
    expect(await screen.findByText('没有匹配的数据集')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '新增数据集' })).not.toBeInTheDocument();
    const reload = deferred<PageResult<Row>>();
    loadResources.mockReturnValueOnce(reload.promise);
    await user.click(screen.getByRole('button', { name: '清除筛选' }));
    await waitFor(() => expect(loadResources).toHaveBeenCalledTimes(3));
    expect(screen.getByRole('region', { name: '数据集' })).toHaveFocus();
    expect(loadResources).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 });
    const keyword = screen.getByLabelText('编码或名称');
    await user.type(keyword, 'more');
    await act(async () => reload.resolve(page([])));
    expect(await screen.findByText('暂无数据集定义')).toBeInTheDocument();
    expect(keyword).toHaveFocus();
    expect(keyword).toHaveValue('more');
  });

  it('retains successful rows when refresh fails and offers retry', async () => {
    const user = userEvent.setup();
    const loadResources = vi.fn()
      .mockResolvedValueOnce(page([{ id: '1', name: '销售数据集' }]))
      .mockRejectedValueOnce(new Error('network'))
      .mockResolvedValueOnce(page([{ id: '1', name: '销售数据集' }]));
    render(<BiResourceTable<Row> title="数据集" rowKey="id" columns={columns} loadResources={loadResources} />);

    expect(await screen.findByText('销售数据集')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '刷新' }));
    expect(await screen.findByText('数据集加载失败')).toBeInTheDocument();
    expect(screen.getByText('销售数据集')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '重试' }));
    await waitFor(() => expect(loadResources).toHaveBeenCalledTimes(3));
  });

  it('does not replace current results with a late response from an older filter', async () => {
    const user = userEvent.setup();
    const old = deferred<PageResult<Row>>();
    const current = deferred<PageResult<Row>>();
    const loadResources = vi.fn<[BiResourceListQuery], Promise<PageResult<Row>>>()
      .mockResolvedValueOnce(page([]))
      .mockReturnValueOnce(old.promise)
      .mockReturnValueOnce(current.promise);
    render(<BiResourceTable<Row> title="数据集" rowKey="id" columns={columns} loadResources={loadResources} />);
    await screen.findByText('暂无数据集定义');

    const input = screen.getByPlaceholderText('编码 / 名称');
    await user.type(input, 'old');
    await user.click(screen.getByRole('button', { name: '查询' }));
    await waitFor(() => expect(loadResources).toHaveBeenCalledTimes(2));
    await user.clear(input);
    await user.type(input, 'new');
    await user.click(screen.getByRole('button', { name: '查询' }));
    await waitFor(() => expect(loadResources).toHaveBeenCalledTimes(3));

    current.resolve(page([{ id: '2', name: '新数据集' }]));
    expect(await screen.findByText('新数据集')).toBeInTheDocument();
    old.resolve(page([{ id: '1', name: '旧数据集' }]));
    await waitFor(() => expect(screen.queryByText('旧数据集')).not.toBeInTheDocument());
    expect(screen.getByText('新数据集')).toBeInTheDocument();
  });
});

it('recovers the previous page when a filtered last page empties without losing other URL state or draft filters', async () => {
  const user = userEvent.setup();
  const load = vi.fn()
    .mockResolvedValueOnce({ ...page([{ id: '21', name: '末页记录' }]), pageNo: 2, total: 21, totalPages: 2 })
    .mockResolvedValueOnce({ ...page([]), pageNo: 2, total: 20, totalPages: 1 })
    .mockResolvedValueOnce(page([{ id: '1', name: '首页记录' }]));
  render(<MemoryRouter initialEntries={['/tables?metricKeyword=keep&datasetEnabled=true&datasetPageNo=2']}>
    <BiResourceTable<Row> title="数据集" rowKey="id" columns={columns} loadResources={load} queryKey="dataset" />
    <QueryLocation />
  </MemoryRouter>);
  await screen.findByText('末页记录');
  const field = screen.getByLabelText('编码或名称');
  await user.type(field, '暂未提交');
  const refresh = screen.getByRole('button', { name: '刷新' });
  await user.click(refresh);
  expect(await screen.findByText('首页记录')).toBeVisible();
  expect(load).toHaveBeenCalledTimes(3);
  expect(load).toHaveBeenLastCalledWith(expect.objectContaining({ pageNo: 1, enabled: true, keyword: undefined }));
  expect(field).toHaveValue('暂未提交');
  expect(refresh).toHaveFocus();
  expect(screen.getByLabelText('查询地址')).toHaveTextContent('metricKeyword=keep');
  expect(screen.getByLabelText('查询地址')).toHaveTextContent('datasetPageNo=1');
});

it('ignores malformed table query values without losing unrelated resource scope or filters', async () => {
  const load = vi.fn().mockResolvedValue(page([{ id: '1', name: '受控数据集' }]));
  render(<MemoryRouter initialEntries={['/tables?metadataScope=GLOBAL&metricKeyword=keep&datasetPageNo=-3&datasetPageSize=999&datasetVersionStatus=NOPE&datasetEnabled=invalid']}>
    <BiResourceTable<Row> title="数据集" rowKey="id" columns={columns} loadResources={load} queryKey="dataset" /><QueryLocation />
  </MemoryRouter>);
  expect(await screen.findByText('受控数据集')).toBeInTheDocument();
  expect(load).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 });
  fireEvent.change(screen.getByLabelText('编码或名称'), { target: { value: 'new' } });
  await userEvent.click(screen.getByRole('button', { name: '查询' }));
  expect(screen.getByLabelText('查询地址')).toHaveTextContent('metadataScope=GLOBAL');
  expect(screen.getByLabelText('查询地址')).toHaveTextContent('metricKeyword=keep');
  expect(screen.getByLabelText('查询地址')).toHaveTextContent('datasetKeyword=new');
  expect(load).toHaveBeenLastCalledWith(expect.objectContaining({ keyword: 'new', pageNo: 1, pageSize: 20 }));
  await userEvent.click(screen.getByRole('button', { name: '重置' }));
  expect(screen.getByLabelText('编码或名称')).toHaveValue('');
  expect(screen.getByLabelText('查询地址')).toHaveTextContent('metricKeyword=keep');
  expect(screen.getByLabelText('查询地址')).not.toHaveTextContent('datasetKeyword=');
});

function QueryLocation() { const location = useLocation(); return <output aria-label="查询地址">{location.search}</output>; }

it('restores saved source scroll once delayed rows and the native layout permit the original offset', async () => {
  const result = deferred<PageResult<Row>>();
  const load = vi.fn().mockReturnValue(result.promise);
  const scroll = vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
  let layoutHeight = window.innerHeight;
  vi.spyOn(document.documentElement, 'scrollHeight', 'get').mockImplementation(() => layoutHeight);
  vi.spyOn(document.body, 'scrollHeight', 'get').mockImplementation(() => layoutHeight);
  let resized: ResizeObserverCallback = () => {};
  vi.stubGlobal('ResizeObserver', class { constructor(callback: ResizeObserverCallback) { resized = callback; } observe() {} disconnect() {} });
  try {
    render(<MemoryRouter initialEntries={[{ pathname: '/tables', state: { biRestoreScrollY: 640 } }]}>
      <BiResourceTable<Row> title="数据集" rowKey="id" columns={columns} loadResources={load} queryKey="dataset" />
    </MemoryRouter>);
    await waitFor(() => expect(load).toHaveBeenCalledOnce());
    expect(scroll).not.toHaveBeenCalled();
    await act(async () => result.resolve(page([{ id: '1', name: '延迟数据集' }])));
    expect(await screen.findByText('延迟数据集')).toBeInTheDocument();
    expect(scroll).not.toHaveBeenCalled();
    layoutHeight = window.innerHeight + 1200;
    await act(async () => resized([], {} as ResizeObserver));
    await waitFor(() => expect(scroll).toHaveBeenCalledWith(0, 640));
    await act(async () => resized([], {} as ResizeObserver));
    expect(scroll).toHaveBeenCalledTimes(1);
  } finally { vi.unstubAllGlobals(); }
});

it('keeps the user scroll position when they move before delayed return data arrives', async () => {
  const result = deferred<PageResult<Row>>();
  const scroll = vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
  vi.spyOn(document.documentElement, 'scrollHeight', 'get').mockReturnValue(window.innerHeight + 2000);
  render(<MemoryRouter initialEntries={[{ pathname: '/tables', state: { biRestoreScrollY: 640 } }]}>
    <BiResourceTable<Row> title="数据集" rowKey="id" columns={columns} loadResources={() => result.promise} queryKey="dataset" />
  </MemoryRouter>);
  fireEvent.wheel(window);
  await act(async () => result.resolve(page([{ id: '1', name: '延迟后数据集' }])));
  expect(await screen.findByText('延迟后数据集')).toBeInTheDocument();
  expect(scroll).not.toHaveBeenCalled();
});

it('submits one routed query without remounting and leaves an initial failure distinct from an empty result', async () => {
  const user = userEvent.setup();
  const load = vi.fn().mockRejectedValueOnce(new Error('offline')).mockResolvedValue(page([]));
  render(<MemoryRouter initialEntries={['/tables?datasetEnabled=false']}>
    <BiResourceTable<Row> title="数据集" rowKey="id" columns={columns} loadResources={load} queryKey="dataset" />
    <QueryLocation />
  </MemoryRouter>);
  expect(await screen.findByText('数据集加载失败')).toBeInTheDocument();
  expect(screen.queryByText('没有匹配的数据集')).not.toBeInTheDocument();
  expect(screen.queryByText('暂无数据集定义')).not.toBeInTheDocument();
  const input = screen.getByLabelText('编码或名称');
  await user.type(input, '部署{enter}');
  expect(await screen.findByText('没有匹配的数据集')).toBeVisible();
  expect(screen.getByLabelText('编码或名称')).toBe(input);
  expect(input).toHaveFocus();
  expect(screen.getByLabelText('生效中的筛选条件')).toHaveTextContent('状态 已停用');
  expect(load).toHaveBeenCalledTimes(2);
  expect(load).toHaveBeenLastCalledWith(
    expect.objectContaining({ keyword: '部署', enabled: false, pageNo: 1, pageSize: 20 })
  );
});
