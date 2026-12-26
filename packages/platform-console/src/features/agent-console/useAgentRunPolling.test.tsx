import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { AgentRunDetail } from '../../entities/agent/types';
import { ApiError } from '../../shared/api/httpClient';
import { useAgentRunPolling, useObservedRun } from './useAgentRunPolling';

const api = vi.hoisted(() => ({ getAgentRun: vi.fn() }));
vi.mock('../../shared/api/agentApi', () => api);
function run(status: 'RUNNING' | 'SUCCEEDED', id = '1') {
  return { run: { runId: id, status }, steps: [], toolCalls: [] } as unknown as AgentRunDetail;
}

describe('useAgentRunPolling', () => {
  it('reports each observed run and status once until the drawer closes', () => {
    const notify = vi.fn();
    const view = renderHook((current?: AgentRunDetail['run']) => {
      useObservedRun(current, (id, status) => notify(id, status));
    }, { initialProps: run('RUNNING').run as AgentRunDetail['run'] | undefined });
    view.rerender(run('RUNNING').run);
    view.rerender(run('SUCCEEDED').run);
    view.rerender(run('SUCCEEDED', '2').run);
    view.rerender(undefined);
    view.rerender(run('SUCCEEDED', '2').run);
    expect(notify.mock.calls).toEqual([
      ['1', 'RUNNING'], ['1', 'SUCCEEDED'], ['2', 'SUCCEEDED'], ['2', 'SUCCEEDED']
    ]);
  });

  afterEach(() => { cleanup(); vi.useRealTimers(); vi.resetAllMocks(); });
  it.each([401, 403, 404, 410])('clears details and stops background reads after HTTP %d', async status => {
    vi.useFakeTimers();
    api.getAgentRun.mockResolvedValueOnce(run('RUNNING')).mockRejectedValue(new ApiError('permission', '不可读取', status));
    const view = renderHook(() => useAgentRunPolling(true, '1'));
    await act(async () => { await vi.advanceTimersByTimeAsync(0); });
    expect(view.result.current.detail?.run.runId).toBe('1');
    await act(async () => { await vi.advanceTimersByTimeAsync(32000); });
    expect(view.result.current.detail).toBeUndefined();
    expect(view.result.current.error).toBe('不可读取');
    expect(api.getAgentRun).toHaveBeenCalledTimes(2);
  });
  it('aborts the previous request on selection change and on unmount', async () => {
    api.getAgentRun.mockReturnValue(new Promise(() => {}));
    const view = renderHook(id => useAgentRunPolling(true, id), { initialProps: '1' });
    view.rerender('2');
    expect(api.getAgentRun.mock.calls[0][1].aborted).toBe(true);
    const current = api.getAgentRun.mock.calls[1][1] as AbortSignal;
    expect(current.aborted).toBe(false);
    view.unmount();
    expect(current.aborted).toBe(true);
  });
  it('refreshes active runs, then stops at terminal status and on close', async () => {
    vi.useFakeTimers();
    api.getAgentRun.mockResolvedValueOnce(run('RUNNING')).mockResolvedValue(run('SUCCEEDED'));
    const hook = renderHook(({ open }) => useAgentRunPolling(open, '1'), { initialProps: { open: true } });
    await act(async () => {});
    expect(hook.result.current.detail?.run.status).toBe('RUNNING');
    await act(async () => { await vi.advanceTimersByTimeAsync(2000); });
    expect(hook.result.current.detail?.run.status).toBe('SUCCEEDED');
    await act(async () => { await vi.advanceTimersByTimeAsync(10000); });
    expect(api.getAgentRun).toHaveBeenCalledTimes(2);
    hook.rerender({ open: false });
    expect(hook.result.current.detail).toBeUndefined();
    await act(async () => { await vi.advanceTimersByTimeAsync(10000); });
    expect(api.getAgentRun).toHaveBeenCalledTimes(2);
  });
  it('discards a slow response from a previous selection and retries read failures', async () => {
    vi.useFakeTimers();
    let resolveOld!: (value: AgentRunDetail) => void;
    api.getAgentRun.mockImplementationOnce(() => new Promise((resolve) => { resolveOld = resolve; }))
      .mockRejectedValueOnce(new Error('暂时断网')).mockResolvedValue(run('SUCCEEDED', '2'));
    const hook = renderHook(({ id }) => useAgentRunPolling(true, id), { initialProps: { id: '1' } });
    hook.rerender({ id: '2' });
    await act(async () => { resolveOld(run('RUNNING')); });
    expect(hook.result.current.detail).toBeUndefined();
    expect(hook.result.current.error).toBe('暂时断网');
    await act(async () => { await vi.advanceTimersByTimeAsync(10000); });
    expect(hook.result.current.detail?.run.runId).toBe('2');
  });
});
