import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { useSandboxResource } from './useSandboxResource';

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((complete) => {
    resolve = complete;
  });
  return { promise, resolve };
}
describe('sandbox refresh lifecycle', () => {
  afterEach(() => {
    cleanup();
    vi.useRealTimers();
  });
  it('ignores out of order responses and stops polling after closing', async () => {
    vi.useFakeTimers();
    const old = deferred<string>();
    const fresh = deferred<string>();
    const load = vi
      .fn()
      .mockReturnValueOnce(old.promise)
      .mockReturnValueOnce(fresh.promise)
      .mockResolvedValue('poll');
    const { result, unmount } = renderHook(() => useSandboxResource(load));
    act(() => {
      void result.current.refresh();
    });
    await act(async () => {
      fresh.resolve('fresh');
    });
    await act(async () => {
      old.resolve('old');
    });
    expect(result.current.data).toBe('fresh');
    await act(async () => {
      vi.advanceTimersByTime(5000);
    });
    expect(result.current.data).toBe('poll');
    unmount();
    const calls = load.mock.calls.length;
    await act(async () => {
      vi.advanceTimersByTime(10000);
      await result.current.refresh();
    });
    expect(load.mock.calls.length).toBe(calls);
  });

  it('keeps a mutation response when an earlier refresh finishes later', async () => {
    const old = deferred<string>();
    const load = () => old.promise;
    const { result } = renderHook(() => useSandboxResource(load));
    act(() => {
      result.current.replaceData('terminated');
    });
    await act(async () => {
      old.resolve('running');
    });
    expect(result.current.data).toBe('terminated');
  });

  it('keeps loaded data visible during background refresh', async () => {
    vi.useFakeTimers();
    const pending = deferred<string>();
    const load = vi
      .fn()
      .mockResolvedValueOnce('loaded')
      .mockReturnValueOnce(pending.promise);
    const { result } = renderHook(() => useSandboxResource(load));
    await act(async () => {});
    await act(async () => {
      vi.advanceTimersByTime(5000);
    });
    expect(result.current.data).toBe('loaded');
    expect(result.current.loading).toBe(false);
    expect(result.current.refreshing).toBe(false);
    await act(async () => {
      pending.resolve('updated');
    });
    expect(result.current.data).toBe('updated');
  });

  it('shows manual refresh progress without hiding the last page or starting a poll', async () => {
    vi.useFakeTimers();
    const pending = deferred<string>();
    const load = vi.fn().mockResolvedValueOnce('first').mockReturnValueOnce(pending.promise);
    const { result } = renderHook(() => useSandboxResource(load));
    await act(async () => {});
    act(() => { void result.current.refresh(); });
    expect(result.current).toMatchObject({ data: 'first', loading: false, refreshing: true });
    act(() => { vi.advanceTimersByTime(5000); });
    expect(load).toHaveBeenCalledTimes(2);
    await act(async () => pending.resolve('next'));
    expect(result.current).toMatchObject({ data: 'next', loading: false, refreshing: false });
  });

  it('does not expose the previous cursor for a render while switching pages', async () => {
    const next = deferred<string>();
    const pageOne = async () => 'first';
    const pageTwo = () => next.promise;
    const seen: Array<[string | undefined, boolean]> = [];
    const { rerender, result } = renderHook((load) => {
      const resource = useSandboxResource(load);
      if (load === pageTwo) seen.push([resource.data, resource.loading]);
      return resource;
    }, { initialProps: pageOne });
    await act(async () => {});
    expect(result.current.data).toBe('first');
    rerender(pageTwo);
    expect(seen[0]).toEqual([undefined, true]);
    await act(async () => next.resolve('second'));
    expect(result.current.data).toBe('second');
    expect(result.current.loading).toBe(false);
  });

  it('retains the selected page while an inactive tab stops polling', async () => {
    vi.useFakeTimers();
    const load = vi.fn().mockResolvedValue('page-two');
    const { result, rerender } = renderHook(
      ({ enabled }) => useSandboxResource(load, enabled),
      { initialProps: { enabled: true } }
    );
    await act(async () => {});
    rerender({ enabled: false });
    await act(async () => {
      vi.advanceTimersByTime(10000);
    });
    expect(result.current.data).toBe('page-two');
    expect(load).toHaveBeenCalledTimes(1);
    rerender({ enabled: true });
    await act(async () => {});
    expect(load).toHaveBeenCalledTimes(2);
  });
});
