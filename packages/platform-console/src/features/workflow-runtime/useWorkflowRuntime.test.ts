import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import { useWorkflowRuntime } from './useWorkflowRuntime';
import type { WorkflowRunRuntime } from '../../entities/workflow/types';

const api = vi.hoisted(() => ({ getWorkflowRunSummary: vi.fn(), getWorkflowRunTemplate: vi.fn(), getWorkflowRunNodeDetail: vi.fn(), getWorkflowRunEvents: vi.fn() }));
vi.mock('../../shared/api/workflowRunApi', () => api);
const runtime = (status = 'ACTIVE') => ({ run: { runId: '1', status }, events: [], nodeRuns: [] }) as unknown as WorkflowRunRuntime;

afterEach(() => { cleanup(); vi.useRealTimers(); vi.resetAllMocks(); vi.unstubAllGlobals(); });

describe('useWorkflowRuntime', () => {
  it('never advances the event cursor while the run summary is missing', async () => {
    api.getWorkflowRunSummary.mockRejectedValueOnce(new Error('offline')).mockResolvedValue(runtime());
    api.getWorkflowRunTemplate.mockResolvedValue({ flowName: '审批流程' });
    api.getWorkflowRunEvents.mockResolvedValue({ events: [{ sequence: 1 }], nextSequence: 1, hasMore: false });
    const { result } = renderHook(() => useWorkflowRuntime('1', true));

    await waitFor(() => expect(result.current.error).toBe(true));
    expect(api.getWorkflowRunTemplate).not.toHaveBeenCalled();
    expect(api.getWorkflowRunEvents).not.toHaveBeenCalled();
    await act(() => result.current.loadRuntime());
    await waitFor(() => expect(result.current.runtime?.events).toEqual([{ sequence: 1 }]));
    expect(api.getWorkflowRunEvents.mock.calls).toEqual([['1', 0, 50]]);
  });

  it('does not follow a late response into a different run', async () => {
    let resolve!: (value: WorkflowRunRuntime) => void;
    api.getWorkflowRunSummary.mockReturnValueOnce(new Promise<WorkflowRunRuntime>(done => { resolve = done; }))
      .mockResolvedValue({ ...runtime(), run: { runId: '2', status: 'COMPLETED' } });
    api.getWorkflowRunTemplate.mockResolvedValue({ flowName: '另一个流程' });
    api.getWorkflowRunEvents.mockResolvedValue({ events: [{ sequence: 1 }], nextSequence: 1, hasMore: false });
    const { result, rerender } = renderHook((id: string) => useWorkflowRuntime(id, true), { initialProps: '1' });

    rerender('2');
    await waitFor(() => expect(result.current.runtime?.events).toHaveLength(1));
    await act(async () => { resolve(runtime()); });
    expect(result.current.runtime?.run.runId).toBe('2');
    expect(api.getWorkflowRunTemplate.mock.calls).toEqual([['2']]);
    expect(api.getWorkflowRunEvents.mock.calls).toEqual([['2', 0, 50]]);
  });

  it('rejects a summary for a different run before loading related data', async () => {
    api.getWorkflowRunSummary.mockResolvedValue(runtime());
    const { result } = renderHook(() => useWorkflowRuntime('2', true));
    await waitFor(() => expect(result.current.error).toBe(true));
    expect(result.current.runtime).toBeUndefined();
    expect(api.getWorkflowRunTemplate).not.toHaveBeenCalled();
    expect(api.getWorkflowRunEvents).not.toHaveBeenCalled();
  });

  it('polls only ACTIVE visible instances and stops after completion', async () => {
    api.getWorkflowRunSummary.mockResolvedValue(runtime());
    api.getWorkflowRunTemplate.mockResolvedValue({ flowName: '审批流程' });
    api.getWorkflowRunEvents.mockResolvedValue({ events: [], nextSequence: 0, hasMore: false });
    const { result } = renderHook(() => useWorkflowRuntime('1', true));
    await waitFor(() => expect(result.current.runtime).toBeDefined());
    vi.useFakeTimers();
    vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
    await act(async () => { vi.advanceTimersByTime(30_000); });
    expect(api.getWorkflowRunSummary).toHaveBeenCalledTimes(1);
    vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('visible');
    api.getWorkflowRunSummary.mockResolvedValue(runtime('COMPLETED'));
    await act(async () => { document.dispatchEvent(new Event('visibilitychange')); });
    expect(result.current.runtime?.run.status).toBe('COMPLETED');
    await act(async () => { vi.advanceTimersByTime(30_000); });
    expect(api.getWorkflowRunSummary).toHaveBeenCalledTimes(2);
    vi.restoreAllMocks();
  });

  it('appends event pages by sequence without losing earlier records on refresh', async () => {
    api.getWorkflowRunSummary.mockResolvedValue(runtime());
    api.getWorkflowRunTemplate.mockResolvedValue({ flowName: '审批流程' });
    const event = (sequence: number) => ({ sequence, eventType: 'UPDATED', occurredAt: '2026-09-07T00:00:00Z', payload: {} });
    api.getWorkflowRunEvents.mockResolvedValueOnce({ events: [event(1), event(2)], nextSequence: 2, hasMore: true }).mockResolvedValueOnce({ events: [event(2), event(3)], nextSequence: 3, hasMore: false });
    const { result } = renderHook(() => useWorkflowRuntime('1', true));
    await waitFor(() => expect(result.current.runtime?.events).toHaveLength(2));
    await act(() => result.current.loadEvents());
    await act(() => result.current.loadRuntime());
    expect(result.current.runtime?.events.map(item => item.sequence)).toEqual([1, 2, 3]);
    expect(api.getWorkflowRunEvents).toHaveBeenLastCalledWith('1', 2, 50);
  });

  it('keeps the newest requested node detail when earlier requests resolve late', async () => {
    api.getWorkflowRunSummary.mockResolvedValue(runtime());
    api.getWorkflowRunTemplate.mockResolvedValue({ flowName: '审批流程' });
    api.getWorkflowRunEvents.mockResolvedValue({ events: [], nextSequence: 0, hasMore: false });
    let resolveOld!: (value: unknown) => void;
    api.getWorkflowRunNodeDetail.mockReturnValueOnce(new Promise(resolve => { resolveOld = resolve; })).mockResolvedValueOnce({ nodeRun: { runId: '1', nodeRunId: 'new' } });
    const { result } = renderHook(() => useWorkflowRuntime('1', true));
    await waitFor(() => expect(result.current.runtime).toBeDefined());
    let old!: Promise<void>;
    act(() => { old = result.current.loadNodeDetail('old'); });
    expect(result.current.detailLoading).toBe(true);
    await act(() => result.current.loadNodeDetail('new'));
    expect(result.current.detailLoading).toBe(false);
    await act(async () => { resolveOld({ nodeRun: { runId: '1', nodeRunId: 'old' } }); await old; });
    expect(result.current.nodeDetail?.nodeRun.nodeRunId).toBe('new');
  });
  it.each([['2', '3'], ['1', '9']])('rejects detail for another run or node (%s, %s) and retries only the current record', async (runId, nodeRunId) => {
    api.getWorkflowRunSummary.mockResolvedValue(runtime());
    api.getWorkflowRunTemplate.mockResolvedValue({ flowName: '审批流程' });
    const current = { nodeRun: { runId: '1', nodeRunId: '3' } };
    api.getWorkflowRunNodeDetail.mockResolvedValueOnce({ nodeRun: { runId, nodeRunId } })
      .mockResolvedValueOnce(current).mockRejectedValueOnce(new Error('offline'));
    const { result } = renderHook(() => useWorkflowRuntime('1', false));
    await waitFor(() => expect(result.current.runtime).toBeDefined());
    await act(() => result.current.loadNodeDetail('3'));
    expect(result.current.detailError).toBe(true);
    expect(result.current.nodeDetail).toBeUndefined();
    await act(() => result.current.loadNodeDetail('3'));
    expect(result.current.detailError).toBe(false);
    expect(result.current.nodeDetail).toEqual(current);
    await act(() => result.current.loadNodeDetail('3'));
    expect(result.current.detailError).toBe(true);
    expect(result.current.nodeDetail).toEqual(current);
    await act(() => result.current.loadNodeDetail(undefined));
    expect(result.current.detailError).toBe(false);
    expect(result.current.nodeDetail).toBeUndefined();
    expect(api.getWorkflowRunNodeDetail).toHaveBeenCalledTimes(3);
  });

  it.each([404, 405])('shows missing event and detail endpoints as errors for status %i', async status => {
    api.getWorkflowRunSummary.mockResolvedValue(runtime());
    api.getWorkflowRunTemplate.mockResolvedValue({ flowName: '审批流程' });
    api.getWorkflowRunEvents.mockRejectedValue(new ApiError('server', 'endpoint unavailable', status));
    api.getWorkflowRunNodeDetail.mockRejectedValue(new ApiError('server', 'endpoint unavailable', status));
    const { result } = renderHook(() => useWorkflowRuntime('1', true));
    await waitFor(() => expect(result.current.eventStatus).toBe('error'));
    await act(() => result.current.loadNodeDetail('missing'));
    expect(result.current.detailError).toBe(true);
  });

});
