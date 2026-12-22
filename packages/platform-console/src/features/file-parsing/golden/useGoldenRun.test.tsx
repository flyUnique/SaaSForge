import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { useGoldenRun } from './useGoldenRun';
import { clearAuthSession, setAuthSession } from '../../../shared/api/authSessionStorage';
const hash = 'a'.repeat(64);
const run = {
  runId: '7',
  asyncJobId: '17',
  mode: 'RULE_REPLAY',
  state: 'RUNNING',
  frozenDigest: hash,
  resumeFromRunId: null,
  reuseDepth: 0,
  caseCount: 0,
  passCount: 0,
  failCount: 0,
  errorCount: 0,
  cancelledCount: 0,
  outputBytes: '0',
  createdAt: 'now',
  deadline: 'later',
  completedAt: null,
  selections: []
};
const wire = (data: unknown) =>
  new Response(JSON.stringify({ success: true, data }));
afterEach(() => {
  cleanup();
  clearAuthSession();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  vi.useRealTimers();
});
it('cancellation fences a late poll so terminal CANCELLED never reopens', async () => {
  let resolveOld: (response: Response) => void = () => undefined;
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) => {
      expect(url).toBe('/api/v1/file-parsing/debug/runs/7/snapshot');
      return new Promise((resolve) => { resolveOld = resolve; });
    })
  );
  const hook = renderHook(() => useGoldenRun('7'));
  await waitFor(() => expect(fetch).toHaveBeenCalled());
  act(() =>
    hook.result.current.acceptCancelled({
      ...run,
      mode: 'RULE_REPLAY',
      state: 'CANCELLED',
      completedAt: 'done'
    })
  );
  await act(async () => {
    resolveOld(wire({ run, cases: [] }));
  });
  expect(hook.result.current.data?.run.state).toBe('CANCELLED');
});

it.each(['hidden', 'closed'])('fences a late in-flight snapshot while %s and loads a fresh snapshot when reopened', async pause => {
  let visibility: DocumentVisibilityState = 'visible';
  vi.spyOn(document, 'visibilityState', 'get').mockImplementation(() => visibility);
  let finish!: (response: Response) => void;
  const signals: AbortSignal[] = [];
  const fetcher = vi.fn((url: string, init: RequestInit) => {
    expect(url).toBe('/api/v1/file-parsing/debug/runs/7/snapshot');
    signals.push(init.signal as AbortSignal);
    if (signals.length === 1) return new Promise<Response>(resolve => { finish = resolve; });
    return Promise.resolve(wire({ run: { ...run, state: 'COMPLETED' }, cases: [] }));
  });
  vi.stubGlobal('fetch', fetcher);
  const hook = renderHook(({ open }) => useGoldenRun('7', undefined, open), { initialProps: { open: true } });
  await waitFor(() => expect(finish).toBeTypeOf('function'));
  if (pause === 'hidden') act(() => { visibility = 'hidden'; document.dispatchEvent(new Event('visibilitychange')); });
  else hook.rerender({ open: false });
  expect(signals[0].aborted).toBe(true);
  await act(async () => { finish(wire({ run, cases: [] })); });
  expect(hook.result.current.data).toBeUndefined();
  expect(fetcher).toHaveBeenCalledOnce();
  if (pause === 'hidden') act(() => { visibility = 'visible'; document.dispatchEvent(new Event('visibilitychange')); });
  else hook.rerender({ open: true });
  await waitFor(() => expect(hook.result.current.data?.run.state).toBe('COMPLETED'));
  expect(fetcher).toHaveBeenCalledTimes(2);
});
it('clears private Run data on a current forbidden response and reports to the workbench owner', async () => {
  const forbidden = vi.fn();
  let deny = false;
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) => {
      expect(url).toBe('/api/v1/file-parsing/debug/runs/7/snapshot');
      return Promise.resolve(
        deny
          ? new Response('{"success":false,"message":"revoked"}', {
              status: 403
            })
          : wire({ run, cases: [] })
      );
    })
  );
  const hook = renderHook(() => useGoldenRun('7', forbidden));
  await waitFor(() => expect(hook.result.current.data?.run.runId).toBe('7'));
  deny = true;
  act(() => hook.result.current.reload());
  await waitFor(() => expect(forbidden).toHaveBeenCalled());
  expect(hook.result.current.data).toBeUndefined();
});

it('polls with bounded backoff, pauses hidden tabs, resumes visibly and aborts on unmount', async () => {
  vi.useFakeTimers();
  let visibility: DocumentVisibilityState = 'visible';
  const signals: AbortSignal[] = [];
  vi.spyOn(document, 'visibilityState', 'get').mockImplementation(
    () => visibility
  );
  const fetcher = vi.fn((url: string, init: RequestInit) => {
    expect(url).toBe('/api/v1/file-parsing/debug/runs/7/snapshot');
    signals.push(init.signal as AbortSignal);
    return Promise.resolve(wire({ run, cases: [] }));
  });
  vi.stubGlobal('fetch', fetcher);
  const hook = renderHook(() => useGoldenRun('7'));
  await act(async () => {
    await vi.advanceTimersByTimeAsync(0);
  });
  expect(fetcher).toHaveBeenCalledTimes(1);
  await act(async () => {
    await vi.advanceTimersByTimeAsync(1000);
  });
  expect(fetcher).toHaveBeenCalledTimes(2);
  await act(async () => {
    await vi.advanceTimersByTimeAsync(1999);
  });
  expect(fetcher).toHaveBeenCalledTimes(2);
  act(() => {
    visibility = 'hidden';
    document.dispatchEvent(new Event('visibilitychange'));
  });
  await act(async () => {
    await vi.advanceTimersByTimeAsync(120000);
  });
  expect(fetcher).toHaveBeenCalledTimes(2);
  await act(async () => {
    visibility = 'visible';
    document.dispatchEvent(new Event('visibilitychange'));
    await vi.advanceTimersByTimeAsync(0);
  });
  expect(fetcher).toHaveBeenCalledTimes(3);
  hook.unmount();
  expect(signals.every((signal) => signal.aborted)).toBe(true);
  await act(async () => {
    await vi.advanceTimersByTimeAsync(120000);
  });
  expect(fetcher).toHaveBeenCalledTimes(3);
});

it('clears the previous Run synchronously when the hook identity changes', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) => {
      if (url === '/api/v1/file-parsing/debug/runs/9/snapshot') return new Promise<Response>(() => undefined);
      expect(url).toBe('/api/v1/file-parsing/debug/runs/7/snapshot');
      return Promise.resolve(wire({ run, cases: [] }));
    })
  );
  const hook = renderHook(({ id }) => useGoldenRun(id), {
    initialProps: { id: '7' }
  });
  await waitFor(() => expect(hook.result.current.data?.run.runId).toBe('7'));
  hook.rerender({ id: '9' });
  expect(hook.result.current.data).toBeUndefined();
});

it('aborts and stops reading when a retained detail is closed, then refreshes on reopen', async () => {
  vi.useFakeTimers();
  const signals: AbortSignal[] = [];
  const fetcher = vi.fn((url: string, init: RequestInit) => {
    expect(url).toBe('/api/v1/file-parsing/debug/runs/7/snapshot');
    signals.push(init.signal as AbortSignal);
    return Promise.resolve(wire({ run, cases: [] }));
  });
  vi.stubGlobal('fetch', fetcher);
  const hook = renderHook(({ open }) => useGoldenRun('7', undefined, open), {
    initialProps: { open: true }
  });
  await act(async () => {
    await vi.advanceTimersByTimeAsync(0);
  });
  expect(fetcher).toHaveBeenCalledTimes(1);
  hook.rerender({ open: false });
  expect(signals.every((signal) => signal.aborted)).toBe(true);
  await act(async () => {
    document.dispatchEvent(new Event('visibilitychange'));
    await vi.advanceTimersByTimeAsync(120000);
  });
  expect(fetcher).toHaveBeenCalledTimes(1);
  hook.rerender({ open: true });
  await act(async () => {
    await vi.advanceTimersByTimeAsync(0);
  });
  expect(fetcher).toHaveBeenCalledTimes(2);
});

it('does not overlap an in-flight snapshot and caps backoff at thirty seconds', async () => {
  vi.useFakeTimers();
  let finish!: (response: Response) => void;
  const fetcher = vi.fn((url: string) => {
    expect(url).toBe('/api/v1/file-parsing/debug/runs/7/snapshot');
    return new Promise<Response>(resolve => { finish = resolve; });
  });
  vi.stubGlobal('fetch', fetcher);
  renderHook(() => useGoldenRun('7'));
  await act(async () => { await vi.advanceTimersByTimeAsync(120000); });
  expect(fetcher).toHaveBeenCalledOnce();
  for (const [index, delay] of [1000, 2000, 5000, 10000, 20000, 30000, 30000].entries()) {
    await act(async () => { finish(wire({ run, cases: [] })); });
    await act(async () => { await vi.advanceTimersByTimeAsync(delay - 1); });
    expect(fetcher).toHaveBeenCalledTimes(index + 1);
    await act(async () => { await vi.advanceTimersByTimeAsync(1); });
    expect(fetcher).toHaveBeenCalledTimes(index + 2);
    await act(async () => { await vi.advanceTimersByTimeAsync(120000); });
    expect(fetcher).toHaveBeenCalledTimes(index + 2);
  }
});

it.each(['COMPLETED', 'CANCELLED', 'ERROR'])('stops polling a terminal %s snapshot', async state => {
  vi.useFakeTimers();
  const fetcher = vi.fn((url: string) => {
    expect(url).toBe('/api/v1/file-parsing/debug/runs/7/snapshot');
    return Promise.resolve(wire({ run: { ...run, state }, cases: [] }));
  });
  vi.stubGlobal('fetch', fetcher);
  const hook = renderHook(() => useGoldenRun('7'));
  await act(async () => { await vi.advanceTimersByTimeAsync(0); });
  expect(hook.result.current.data?.run.state).toBe(state);
  await act(async () => { await vi.advanceTimersByTimeAsync(120000); });
  expect(fetcher).toHaveBeenCalledOnce();
});

it.each(['malformed cases', 'foreign run', 'missing endpoint'])('does not expose invalid data or fall back after %s', async failure => {
  const fetcher = vi.fn((url: string) => {
    expect(url).toBe('/api/v1/file-parsing/debug/runs/7/snapshot');
    return Promise.resolve(failure === 'missing endpoint'
      ? new Response('{"success":false,"message":"missing snapshot"}', { status: 404 })
      : wire(failure === 'foreign run' ? { run: { ...run, runId: '8' }, cases: [] } : { run, cases: [{ runCaseId: 8 }] }));
  });
  vi.stubGlobal('fetch', fetcher);
  const hook = renderHook(() => useGoldenRun('7'));
  await waitFor(() => expect(hook.result.current.error).toBeTruthy());
  expect(hook.result.current.data).toBeUndefined();
  expect(fetcher).toHaveBeenCalledOnce();
});

it.each(['success', 'forbidden'])('ignores a late snapshot %s after selecting another Run', async late => {
  let finish!: (response: Response) => void;
  const forbidden = vi.fn();
  const fetcher = vi.fn((url: string) => {
    if (url === '/api/v1/file-parsing/debug/runs/7/snapshot') return new Promise<Response>(resolve => { finish = resolve; });
    expect(url).toBe('/api/v1/file-parsing/debug/runs/9/snapshot');
    return Promise.resolve(wire({ run: { ...run, runId: '9', state: 'COMPLETED' }, cases: [] }));
  });
  vi.stubGlobal('fetch', fetcher);
  const hook = renderHook(({ id }) => useGoldenRun(id, forbidden), { initialProps: { id: '7' } });
  await waitFor(() => expect(finish).toBeTypeOf('function'));
  hook.rerender({ id: '9' });
  await waitFor(() => expect(hook.result.current.data?.run.runId).toBe('9'));
  await act(async () => { finish(late === 'success' ? wire({ run, cases: [] }) : new Response('{"success":false,"message":"old forbidden"}', { status: 403 })); });
  expect(hook.result.current.data?.run.runId).toBe('9');
  expect(hook.result.current.error).toBeUndefined();
  expect(forbidden).not.toHaveBeenCalled();
});

it.each(['success', 'forbidden'])('ignores a late snapshot %s from a replaced authentication session', async late => {
  const session = { accessToken: 'token', refreshToken: 'refresh', sessionId: '1',
    accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-01-01T00:00:00Z' };
  setAuthSession({ ...session, version: 'old-session' });
  let finish!: (response: Response) => void;
  const forbidden = vi.fn();
  vi.stubGlobal('fetch', vi.fn((url: string) => {
    expect(url).toBe('/api/v1/file-parsing/debug/runs/7/snapshot');
    return new Promise<Response>(resolve => { finish = resolve; });
  }));
  const hook = renderHook(() => useGoldenRun('7', forbidden));
  await waitFor(() => expect(finish).toBeTypeOf('function'));
  setAuthSession({ ...session, version: 'new-session' });
  await act(async () => { finish(late === 'success' ? wire({ run, cases: [] }) : new Response('{"success":false,"message":"old forbidden"}', { status: 403 })); });
  expect(hook.result.current.data).toBeUndefined();
  expect(hook.result.current.error).toBeUndefined();
  expect(forbidden).not.toHaveBeenCalled();
});
