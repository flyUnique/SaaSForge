import { act, renderHook, waitFor } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import type { PageQuery, PageResult } from '../api/pageTypes';
import { usePaginationState } from './usePaginationState';
import { usePageRequest } from './usePageRequest';

const page = (name: string): PageResult<string> => ({
  pageNo: 1, pageSize: 20, total: 1, items: [name], totalPages: 1, hasNext: false
});
const app = { ownerScope: 'APP', pageNo: 1, pageSize: 20 };
const tenant = { ...app, ownerScope: 'TENANT' };

it('discards previous scope success, failure and loading even after switching back', async () => {
  const pending: Array<{ resolve: (value: PageResult<string>) => void; reject: (reason: Error) => void }> = [];
  const load = vi.fn(() =>
    new Promise<PageResult<string>>((resolve, reject) => pending.push({ resolve, reject })));
  const { result, rerender } = renderHook(
    query => usePageRequest(true, load, query, '查询失败'), { initialProps: app }
  );
  rerender(tenant);
  rerender(app);
  await act(async () => pending[0].resolve(page('过期结果')));
  await act(async () => pending[1].reject(new Error('过期错误')));
  expect(result.current.loading).toBe(true);
  expect(result.current.page.items).toEqual([]);
  expect(result.current.error).toBeUndefined();
  await act(async () => pending[2].resolve(page('新结果')));
  expect(result.current.page.items).toEqual(['新结果']);
  expect(result.current.loading).toBe(false);
});

it('retains rows only on same-query refresh and retries the visible scope after a failed switch', async () => {
  const load = vi.fn(async (query: typeof app) => page(query.ownerScope));
  const { result, rerender, unmount } = renderHook(
    ({ active, query }) => usePageRequest(active, load, query, '查询失败'),
    { initialProps: { active: true, query: app } }
  );
  await waitFor(() => expect(result.current.hasResult).toBe(true));
  const delayedRefresh = result.current.reload;
  load.mockRejectedValueOnce(new Error());
  await act(delayedRefresh);
  expect(result.current.page.items).toEqual(['APP']);
  expect(result.current.error).toBe('查询失败');
  load.mockRejectedValueOnce(new Error());
  rerender({ active: true, query: tenant });
  expect(result.current.page.items).toEqual([]);
  await waitFor(() => expect(result.current.error).toBe('查询失败'));
  expect(result.current.hasResult).toBe(false);
  await act(delayedRefresh);
  expect(result.current.page.items).toEqual(['TENANT']);
  expect(result.current.error).toBeUndefined();
  rerender({ active: false, query: tenant });
  await act(delayedRefresh);
  unmount();
  await delayedRefresh();
  expect(load).toHaveBeenCalledTimes(4);
});

it('moves to the last available page after a deletion, with no retry loop on an empty first page', async () => {
  const load = vi.fn(async (query: PageQuery) => ({
    ...page(''), ...query, total: 0, totalPages: 0, items: []
  }));
  const { result } = renderHook(() => {
    const { pageQuery, setPage } = usePaginationState({ pageNo: 3 });
    return usePageRequest(true, load, pageQuery, '查询失败', setPage);
  });
  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(result.current.page.pageNo).toBe(1);
  expect(load).toHaveBeenCalledTimes(2);
});

it('retains only the same mounted list while detail is open and reloads on return', async () => {
  type Props = { active: boolean | 'paused'; query: typeof app };
  const load = vi.fn(async (query: typeof app) => page(query.ownerScope));
  const { result, rerender } = renderHook(
    ({ active, query }: Props) => usePageRequest(active, load, query, '查询失败'),
    { initialProps: { active: true, query: app } as Props }
  );
  await waitFor(() => expect(result.current.hasResult).toBe(true));
  rerender({ active: 'paused', query: app });
  await act(result.current.reload);
  expect(result.current.page.items).toEqual(['APP']);
  expect(load).toHaveBeenCalledOnce();
  rerender({ active: true, query: app });
  await waitFor(() => expect(load).toHaveBeenCalledTimes(2));
  rerender({ active: 'paused', query: tenant });
  expect(result.current.page.items).toEqual([]);
  rerender({ active: false, query: app });
  expect(result.current.page.items).toEqual([]);
});

it('returns only the currently applied page for a readback and keeps failed refreshes distinct', async () => {
  const load = vi.fn(async (query: typeof app) => page(query.ownerScope));
  const { result, rerender } = renderHook(
    query => usePageRequest(true, load, query, reason => reason instanceof Error ? reason.message : '读取失败'),
    { initialProps: app }
  );
  await waitFor(() => expect(result.current.hasResult).toBe(true));
  await act(async () => {
    expect(await result.current.reloadAndRead()).toEqual(page('APP'));
  });
  let release!: (value: PageResult<string>) => void;
  load.mockImplementationOnce(() => new Promise<PageResult<string>>(resolve => { release = resolve; }));
  let pending!: Promise<PageResult<string> | undefined>;
  act(() => { pending = result.current.reloadAndRead(); });
  rerender(tenant);
  await waitFor(() => expect(result.current.page.items).toEqual(['TENANT']));
  await act(async () => {
    release(page('APP'));
    expect(await pending).toBeUndefined();
  });
  load.mockRejectedValueOnce(new Error('读取中断'));
  await act(async () => {
    expect(await result.current.reloadAndRead()).toBeUndefined();
  });
  expect(result.current.page.items).toEqual(['TENANT']);
  expect(result.current.error).toBe('读取中断');
  expect(load).toHaveBeenCalledTimes(5);
});
