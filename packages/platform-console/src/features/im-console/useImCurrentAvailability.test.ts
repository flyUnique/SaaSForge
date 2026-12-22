import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { parseAvailability } from '../../entities/im/catalog';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { imApi } from '../../shared/api/im/imApi';
import { useImCurrentAvailability } from './useImCurrentAvailability';

const initial = parseAvailability(fixtures.availability);
function visibility(state: 'hidden' | 'visible') {
  Object.defineProperty(document, 'visibilityState', { configurable: true, value: state });
  act(() => { document.dispatchEvent(new Event('visibilitychange')); });
}

beforeEach(() => { vi.useFakeTimers(); });
afterEach(() => {
  delete (document as { visibilityState?: string }).visibilityState;
  vi.restoreAllMocks();
  vi.useRealTimers();
});

it('withdraws access when hidden, suppresses background polls and restores only after a fresh check', async () => {
  let release!: (value: typeof initial) => void;
  const read = vi.spyOn(imApi, 'availability').mockImplementationOnce(() =>
    new Promise<typeof initial>(resolve => { release = resolve; })).mockResolvedValue(initial);
  const refresh = vi.fn();
  const { result } = renderHook(() => useImCurrentAvailability(initial, refresh));
  act(() => { result.current.refresh(); });
  visibility('hidden');
  expect(result.current.value).toBeUndefined();
  expect(read.mock.calls[0][0]?.aborted).toBe(true);
  await act(async () => { release(initial); await vi.advanceTimersByTimeAsync(30000); });
  expect(read).toHaveBeenCalledTimes(1);
  expect(result.current.value).toBeUndefined();
  visibility('visible');
  expect(result.current.value).toBeUndefined();
  await act(async () => {});
  expect(read).toHaveBeenCalledTimes(2);
  expect(result.current.value).toEqual(initial);
  expect(refresh).toHaveBeenCalledTimes(1);
});

it('releases a timed-out request even if the transport ignores abort and rechecks after recovery', async () => {
  const read = vi.spyOn(imApi, 'availability').mockImplementationOnce(() => new Promise<never>(() => {}))
    .mockResolvedValue(initial);
  const refresh = vi.fn();
  const { result, unmount } = renderHook(() => useImCurrentAvailability(initial, refresh));
  act(() => { result.current.refresh(); });
  await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
  expect(result.current.value).toBeUndefined();
  expect(result.current.error).toContain('超时');
  await act(async () => { result.current.refresh(); });
  expect(read).toHaveBeenCalledTimes(2);
  expect(result.current.value).toEqual(initial);
  expect(result.current.error).toBe('');
  expect(refresh).toHaveBeenCalledTimes(1);
  unmount();
  expect(vi.getTimerCount()).toBe(0);
});
