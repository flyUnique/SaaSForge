import { act, renderHook, waitFor } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import type { PageResult } from '../api/pageTypes';
import { usePagedOptions } from './usePagedOptions';

const itemId = (item: { id: string }) => item.id;
function page(pageNo: number, ...ids: string[]) {
  return { pageNo, pageSize: 20, items: ids.map(id => ({ id })), total: 21, totalPages: 2, hasNext: pageNo === 1 };
}

it('aborts the previous lookup and keeps only the current results even when the old response arrives late', async () => {
  let resolve!: (value: PageResult<{ id: string }>) => void;
  const slow = vi.fn((number: number, signal: AbortSignal) => {
    expect(number).toBe(1);
    expect(signal.aborted).toBe(false);
    return new Promise<PageResult<{ id: string }>>(done => { resolve = done; });
  });
  const current = vi.fn(async () => page(1, 'new'));
  const { result, rerender } = renderHook(({ active }) => usePagedOptions(active ? current : slow, itemId),
    { initialProps: { active: false } });
  expect(slow).toHaveBeenCalledTimes(1);
  rerender({ active: true });
  expect(slow.mock.calls[0][1].aborted).toBe(true);
  await waitFor(() => expect(result.current.items).toEqual([{ id: 'new' }]));
  await act(async () => resolve(page(1, 'old')));
  expect(result.current.items).toEqual([{ id: 'new' }]);
});

it('retains earlier options on a failed page, retries only that page and deduplicates boundaries', async () => {
  const load = vi.fn(async (n: number) => page(n, 'one', 'two'))
    .mockResolvedValueOnce(page(1, 'one')).mockRejectedValueOnce(new Error('offline'));
  const { result } = renderHook(() => usePagedOptions(load, itemId));
  await waitFor(() => expect(result.current.loadMore).toBeDefined());
  await act(async () => { result.current.loadMore?.(); result.current.loadMore?.(); });
  expect(load).toHaveBeenCalledTimes(2);
  expect(result.current.items).toEqual([{ id: 'one' }]);
  expect(result.current.retry).toBeDefined();
  await act(async () => { result.current.retry?.(); });
  expect(result.current.items.map(itemId)).toEqual(['one', 'two']);
  expect(load.mock.calls.map(([number]) => number)).toEqual([1, 2, 2]);
  expect(result.current.loadMore).toBeUndefined();
  expect(result.current.retry).toBeUndefined();
});

it('refreshes from page one and ignores an outstanding request for more options', async () => {
  let resolve!: (value: PageResult<{ id: string }>) => void;
  const load = vi.fn<[number, AbortSignal], Promise<PageResult<{ id: string }>>>()
    .mockResolvedValue(page(1, 'new'))
    .mockResolvedValueOnce(page(1, 'old'))
    .mockImplementationOnce(() => new Promise<PageResult<{ id: string }>>(done => { resolve = done; }));
  const { result } = renderHook(() => usePagedOptions(load, itemId));
  await waitFor(() => expect(result.current.loadMore).toBeDefined());
  act(() => { result.current.loadMore?.(); });
  act(() => result.current.reload());
  expect(load.mock.calls[1][1].aborted).toBe(true);
  await waitFor(() => expect(result.current.items).toEqual([{ id: 'new' }]));
  await act(async () => resolve(page(2, 'late')));
  expect(result.current.items).toEqual([{ id: 'new' }]);
  expect(load.mock.calls.map(([number]) => number)).toEqual([1, 2, 1]);
});
