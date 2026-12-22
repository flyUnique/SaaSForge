import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import { useAgentRunEvents } from './useAgentRunEvents';

const api = vi.hoisted(() => ({ listAgentRunEvents: vi.fn(), streamAgentRunEvents: vi.fn() }));
vi.mock('../../shared/api/agentApi', () => api);

const item = (sequence: string) => ({ eventId: sequence, sequence, runId: '1', eventType: 'UPDATED' });

describe('useAgentRunEvents', () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => { cleanup(); vi.useRealTimers(); vi.resetAllMocks(); });

  it('resumes after the largest exact sequence and aborts the stream for the final page', async () => {
    const low = '9007199254740992';
    const high = '9007199254740993';
    api.listAgentRunEvents.mockResolvedValueOnce({ items: [item(high), item(low)] })
      .mockResolvedValueOnce({ items: [item(high), item('9007199254740994')] });
    api.streamAgentRunEvents.mockImplementation((_id, receive, options) => {
      options.onOpen();
      receive(item(low));
      return new Promise(() => {});
    });
    const view = renderHook(active => useAgentRunEvents('1', active), { initialProps: true });
    await act(async () => {});
    expect(view.result.current.mode).toBe('connected');
    expect(view.result.current.events.map(e => e.eventId)).toEqual([low, high]);
    const options = api.streamAgentRunEvents.mock.calls[0][2];
    expect(options.lastEventId).toBe(high);
    view.rerender(false);
    await act(async () => { await vi.advanceTimersByTimeAsync(10000); });
    expect(options.signal.aborted).toBe(true);
    expect(api.listAgentRunEvents.mock.calls[1][1].afterSequence).toBe(high);
    expect(view.result.current.mode).toBe('complete');
    expect(view.result.current.events).toHaveLength(3);
    expect(api.listAgentRunEvents).toHaveBeenCalledTimes(2);
  });

  it('uses one incremental timer after a network failure and clears events on a permission denial', async () => {
    api.listAgentRunEvents.mockResolvedValueOnce({ items: [item('1')] })
      .mockRejectedValueOnce(new Error('暂时断网'))
      .mockResolvedValueOnce({ items: [item('2')] })
      .mockRejectedValue(new ApiError('permission', '权限已收回', 403));
    api.streamAgentRunEvents.mockRejectedValue(new Error('连接断开'));
    const view = renderHook(() => useAgentRunEvents('1', true));
    await act(async () => { await vi.advanceTimersByTimeAsync(0); });
    expect(view.result.current.mode).toBe('polling');
    await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
    expect(view.result.current.events).toHaveLength(2);
    await act(async () => { await vi.advanceTimersByTimeAsync(30000); });
    expect(view.result.current.mode).toBe('stopped');
    expect(view.result.current.events).toHaveLength(0);
    expect(api.listAgentRunEvents).toHaveBeenCalledTimes(4);
    expect(api.streamAgentRunEvents).toHaveBeenCalledOnce();
  });

  it('does not fall back to background requests after a denied stream', async () => {
    api.listAgentRunEvents.mockResolvedValue({ items: [item('1')] });
    api.streamAgentRunEvents.mockRejectedValue(new ApiError('auth', '已退出', 401));
    const view = renderHook(() => useAgentRunEvents('1', true));
    await act(async () => { await vi.advanceTimersByTimeAsync(50000); });
    expect(view.result.current.mode).toBe('stopped');
    expect(view.result.current.error).toBe('已退出');
    expect(view.result.current.events).toHaveLength(0);
    expect(api.listAgentRunEvents).toHaveBeenCalledOnce();
  });

  it('discards late events for the previous selection and cancels its reader', async () => {
    let resolve!: (result: unknown) => void;
    api.listAgentRunEvents.mockReturnValueOnce(new Promise(done => { resolve = done; }))
      .mockResolvedValueOnce({ items: [{ ...item('11'), runId: '2' }] });
    const view = renderHook(id => useAgentRunEvents(id, false), { initialProps: '1' });
    view.rerender('2');
    await act(async () => resolve({ items: [item('1')] }));
    expect(api.listAgentRunEvents.mock.calls[0][2].aborted).toBe(true);
    expect(view.result.current.events.map(e => e.runId)).toEqual(['2']);
  });
});
