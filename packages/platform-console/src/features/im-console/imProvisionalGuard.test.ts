import { agUiReplay } from '../../shared/api/im/imAgUi.test-support';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { parseEvent } from '../../entities/im/events';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import { applyImEvent, emptyImTimeline, verifyImProvisional } from './imTimeline';
import { createImProvisionalGuard } from './imProvisionalGuard';
const event = (change: Record<string, unknown> = {}) => parseEvent({ ...fixtures.event, cursor: '100', runId: '72', invocationId: '81', attemptNo: 1, kind: 'STREAM_DELTA', lifecycle: 'ACTIVE', text: 'original', ...change });
const response = (item: ReturnType<typeof event> | null) => new Response(JSON.stringify({ success: true, data: agUiReplay(item ? [item] : [], item?.cursor ?? '100') }), { status: 200 });
beforeEach(() => { replaceAuthSession({ accessToken: 'test', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); vi.useFakeTimers(); });
afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); });
function harness() {
  let state = emptyImTimeline(); let canonical = 0;
  const abort = new AbortController();
  const guard = createImProvisionalGuard('21', { signal: abort.signal, current: () => !abort.signal.aborted,
    verify: (anchor, verdict, error) => { state = verifyImProvisional(state, anchor, verdict, error); },
    canonical: () => { canonical++; } });
  return { guard, close: () => { abort.abort(); guard.close(); }, state: () => state, canonical: () => canonical,
    add: (item = event()) => { state = applyImEvent(state, item); guard.observe(item); } };
}
describe('current authorization for cached provisional output', () => {
  it.each(['EXPIRED', 'SOURCE_UNAVAILABLE', 'ABORTED', 'MISSING'] as const)('withdraws an old ACTIVE replay when the exact event is now %s', async (lifecycle) => {
    const h = harness(); h.add();
    vi.stubGlobal('fetch', vi.fn(async (url: string) => { expect(url).toBe('/api/v1/im/conversations/21/ag-ui/events?after=99&limit=1'); return response(lifecycle === 'MISSING' ? null : event({ lifecycle, text: null })); }));
    await h.guard.probe();
    expect(h.state().provisional['72'].text).toBe('');
    expect(h.state().provisional['72'].status).toBe(lifecycle === 'MISSING' ? 'ABORTED' : lifecycle);
    h.close();
  });
  it('does not append replay text or change the live cursor on ACTIVE/VALIDATED probes', async () => {
    const h = harness(); h.add();
    vi.stubGlobal('fetch', vi.fn(async () => response(event({ lifecycle: 'VALIDATED', text: 'original' }))));
    await h.guard.probe(); await h.guard.probe();
    expect(h.state().provisional['72'].text).toBe('original');
    expect(h.state().provisional['72'].status).toBe('WAITING_MESSAGE');
    expect(h.guard.anchors()[0].cursor).toBe('100');
    h.close();
  });
  it('hides on network failure and a silent probe timeout, with one batch in flight and periodic recovery', async () => {
    const h = harness(); h.add(); let calls = 0;
    vi.stubGlobal('fetch', vi.fn((_url: string, init: RequestInit) => new Promise<Response>((_resolve, reject) => {
      calls++; init.signal?.addEventListener('abort', () => reject(new DOMException('timeout', 'AbortError')));
    })));
    await vi.advanceTimersByTimeAsync(10000);
    void h.guard.probe(); void h.guard.probe();
    expect(calls).toBe(1);
    await vi.advanceTimersByTimeAsync(5000);
    expect(h.state().provisional['72'].verified).toBe(false);
    expect(h.state().provisional['72'].verificationError).toContain('超时');
    expect(h.state().provisional['72'].status).toBe('STREAMING');
    vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('disconnected'); }));
    await vi.advanceTimersByTimeAsync(10000);
    expect(h.state().provisional['72'].verified).toBe(false);
    h.close();
  });
  it('withdraws a canonical probe and triggers a real authorized message refresh without inventing a message', async () => {
    const h = harness(); h.add();
    vi.stubGlobal('fetch', vi.fn(async () => response(event({ lifecycle: 'CANONICAL', text: null }))));
    await h.guard.probe();
    expect(h.state().provisional['72']).toBeUndefined(); expect(h.state().messages).toEqual([]); expect(h.canonical()).toBe(1);
    h.close();
  });
  it('cannot let a late old attempt probe hide a newer invocation', async () => {
    const h = harness(); h.add(); let finish!: (response: Response) => void;
    vi.stubGlobal('fetch', vi.fn(() => new Promise<Response>((resolve) => { finish = resolve; })));
    const probing = h.guard.probe();
    await vi.advanceTimersByTimeAsync(0);
    h.add(event({ cursor: '101', invocationId: '82', kind: 'STREAM_STARTED', text: null }));
    h.add(event({ cursor: '102', invocationId: '82', text: 'new attempt' }));
    finish(response(event({ lifecycle: 'SOURCE_UNAVAILABLE', text: null })));
    await probing;
    expect(h.state().provisional['72'].text).toBe('new attempt'); expect(h.state().provisional['72'].verified).toBe(true);
    h.close();
  });
  it('hides cached text before reauthorizing on visibility restoration and caps attempts at sixteen', async () => {
    const h = harness(); for (let run = 1; run <= 17; run++) h.add(event({ runId: String(run), invocationId: String(run + 100) }));
    expect(h.guard.anchors()).toHaveLength(16); expect(Object.keys(h.state().provisional)).toHaveLength(16);
    expect(h.state().provisional['1']).toBeUndefined();
    let finish!: (response: Response) => void;
    vi.stubGlobal('fetch', vi.fn(() => new Promise<Response>((resolve) => { finish = resolve; })));
    document.dispatchEvent(new Event('visibilitychange'));
    expect(Object.values(h.state().provisional).every((item) => !item.verified)).toBe(true);
    await vi.advanceTimersByTimeAsync(0);
    h.close(); if (finish) finish(response(null));
  });
});
