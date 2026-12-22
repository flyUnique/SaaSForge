import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import { MAX_PAGE_SIZE } from '../../shared/api/pageTypes';
import { useAgentRunInvocations } from './useAgentRunInvocations';

const list = vi.hoisted(() => vi.fn());
vi.mock('../../shared/api/aiInvocationApi', () => ({ listAiInvocations: list }));

const usage = { promptTokens: 2, completionTokens: 1 };
function calls(count = 1, pageNo = 1, runId = '7') {
  const offset = (pageNo - 1) * MAX_PAGE_SIZE;
  return {
    total: count, pageNo, pageSize: MAX_PAGE_SIZE, totalPages: Math.ceil(count / MAX_PAGE_SIZE),
    hasNext: count > pageNo * MAX_PAGE_SIZE,
    items: Array.from({ length: Math.min(count - offset, MAX_PAGE_SIZE) }, (_, index) => ({
      bizType: 'AGENT_RUN', bizId: runId, invocationId: String(offset + index + 1), resultSummaryPayload: JSON.stringify(usage)
    }))
  };
}

describe('useAgentRunInvocations', () => {
  afterEach(() => { cleanup(); list.mockReset(); });

  it('distinguishes no invocations from missing, malformed and unreported usage', async () => {
    const { result, rerender } = renderHook((id: string) => useAgentRunInvocations(id, true), { initialProps: '' });
    expect(list).not.toHaveBeenCalled();
    list.mockResolvedValueOnce(calls(0));
    rerender('7');
    await waitFor(() => expect(result.current.tokens).toBe(0n));
    for (const payload of ['{}', 'bad JSON', '{"streamAccounting":{"usage":null}}', '{"promptTokens":1,"completionTokens":-1}']) {
      const page = calls();
      page.items[0].resultSummaryPayload = payload;
      list.mockResolvedValueOnce(page);
      act(result.current.refresh);
      await waitFor(() => expect(result.current.busy).toBe(false));
      expect(result.current.tokens).toBeUndefined();
      expect(result.current.calls?.items).toHaveLength(1);
    }
  });

  it('only totals a complete terminal run and does not round large sums or refetch on a repeated next click', async () => {
    const last = calls(101, 2);
    last.items[0].resultSummaryPayload = JSON.stringify({
      streamAccounting: { usage: { promptTokens: Number.MAX_SAFE_INTEGER, completionTokens: 2 } }
    });
    list.mockResolvedValueOnce(calls(101)).mockResolvedValueOnce(last);
    const { result } = renderHook(() => useAgentRunInvocations('7', true));
    await waitFor(() => expect(result.current.calls?.hasNext).toBe(true));
    expect(result.current.tokens).toBeUndefined();
    act(() => { result.current.next(); result.current.next(); });
    await waitFor(() => expect(result.current.busy).toBe(false));
    expect(result.current.tokens).toBe(BigInt(Number.MAX_SAFE_INTEGER) + 302n);
    expect(list.mock.calls.map(([query]) => query.pageNo)).toEqual([1, 2]);
  });

  it.each(['duplicate', 'total', 'owner'])('rejects an inconsistent %s page and retries the same page', async kind => {
    const invalid = calls(101, 2);
    if (kind === 'duplicate') invalid.items[0].invocationId = '12';
    if (kind === 'total') invalid.total = 102;
    if (kind === 'owner') invalid.items[0].bizId = '8';
    list.mockResolvedValueOnce(calls(101)).mockResolvedValueOnce(invalid).mockResolvedValueOnce(calls(101, 2));
    const { result } = renderHook(() => useAgentRunInvocations('7', true));
    await waitFor(() => expect(result.current.calls?.hasNext).toBe(true));
    act(result.current.next);
    await waitFor(() => expect(result.current.error).toBeTruthy());
    expect(result.current.calls?.items).toHaveLength(100);
    expect(result.current.tokens).toBeUndefined();
    act(result.current.next);
    await waitFor(() => expect(result.current.tokens).toBe(303n));
    expect(result.current.error).toBeUndefined();
    expect(list.mock.calls.map(([query]) => query.pageNo)).toEqual([1, 2, 2]);
  });

  it('drops earlier pages if access is revoked while loading more', async () => {
    list.mockResolvedValueOnce(calls(101)).mockRejectedValueOnce(new ApiError('permission', '权限已收回', 403));
    const { result } = renderHook(() => useAgentRunInvocations('7', true));
    await waitFor(() => expect(result.current.calls?.hasNext).toBe(true));
    act(result.current.next);
    await waitFor(() => expect(result.current.error).toBe('权限已收回'));
    expect(result.current.calls).toBeUndefined();
    expect(result.current.tokens).toBeUndefined();
    act(result.current.next);
    expect(list).toHaveBeenCalledTimes(2);
  });

  it('aborts replaced reads, refreshes at terminal state and ignores late responses', async () => {
    let resolve!: (page: ReturnType<typeof calls>) => void;
    list.mockReturnValueOnce(new Promise(done => { resolve = done; }))
      .mockResolvedValueOnce(calls(1, 1, '8')).mockResolvedValueOnce(calls(2, 1, '8'));
    const { result, rerender } = renderHook(({ id, terminal }) => useAgentRunInvocations(id, terminal),
      { initialProps: { id: '7', terminal: false } });
    const signal = list.mock.calls[0][1] as AbortSignal;
    rerender({ id: '8', terminal: false });
    expect(signal.aborted).toBe(true);
    await waitFor(() => expect(result.current.calls?.total).toBe(1));
    expect(result.current.tokens).toBeUndefined();
    rerender({ id: '8', terminal: true });
    await waitFor(() => expect(result.current.tokens).toBe(6n));
    await act(async () => { resolve(calls()); });
    expect(result.current.tokens).toBe(6n);
    expect(list).toHaveBeenCalledTimes(3);
  });
});
