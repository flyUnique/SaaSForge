import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { fixtures, id } from '../../../entities/im/fixtures.test-support';
import { clearAuthSession, replaceAuthSession, setAuthSession } from '../authSessionStorage';
import { createImStreamSession } from './imStream';
import { agUiFact, agUiFrame, agUiHeartbeat } from './imAgUi.test-support';
const encode = (data: Record<string, unknown> = fixtures.event, cursor = id, kind = 'STREAM_DELTA') =>
  kind === 'heartbeat' ? agUiHeartbeat(cursor) : agUiFrame(cursor, agUiFact(data, '61'));
beforeEach(() => { setAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
function serve(text: string) {
  const bytes = new TextEncoder().encode(text);
  vi.stubGlobal('fetch', () => Promise.resolve(new Response(new ReadableStream({ start(controller) {
    for (let i = 0; i < bytes.length; i += 3) controller.enqueue(bytes.slice(i, i + 3));
    controller.close();
  } }), { headers: { 'Content-Type': 'text/event-stream' } })));
}
it('parses fragmented actual SSE and resumes from the last successfully applied event without numeric coercion', async () => {
  const session = createImStreamSession('61');
  const applied: unknown[] = [];
  const controller = new AbortController();
  serve(encode({ ...fixtures.event, text: '文字' }) + encode({ ...fixtures.event, text: '文字' }) + encode({}, id, 'heartbeat'));
  await session.connect({ signal: controller.signal, isCurrent: () => true, onEvent: (event) => { applied.push(event); } });
  expect(applied).toEqual([{ ...fixtures.event, text: '文字' }]);
  expect(session.cursor()).toBe(id);
  let last: Headers | undefined;
  vi.stubGlobal('fetch', (_url: string, init: RequestInit) => { last = new Headers(init.headers); return Promise.resolve(new Response('', { headers: { 'Content-Type': 'text/event-stream' } })); });
  await session.connect({ signal: controller.signal, isCurrent: () => true, onEvent: () => {} });
  expect(last?.get('Last-Event-ID')).toBe(id);
});
it('never advances on invalid frame, rejected synchronous application or stale selection', async () => {
  const session = createImStreamSession('61');
  const options = { signal: new AbortController().signal, isCurrent: () => true, onEvent: () => {} };
  serve(agUiFrame(id, { ...agUiFact(fixtures.event), messageId: 'wrong-message' }));
  await expect(session.connect(options)).rejects.toThrow();
  expect(session.cursor()).toBe('0');
  serve(encode());
  await expect(session.connect({ ...options, onEvent: () => { throw new Error('apply failed'); } })).rejects.toThrow();
  expect(session.cursor()).toBe('0');
  serve(encode());
  await expect(session.connect({ ...options, isCurrent: () => false })).rejects.toThrow();
  expect(session.cursor()).toBe('0');
});
it('keeps terminal and withdrawal events as events and waits for actual MESSAGE instead of manufacturing a final answer', async () => {
  const session = createImStreamSession('61'); const events: string[] = [];
  serve(encode({ ...fixtures.event, lifecycle: 'SOURCE_UNAVAILABLE', text: null })
    + encode({ ...fixtures.event, cursor: '9007199254740994', kind: 'RUN_TERMINAL', lifecycle: null, text: null }, '9007199254740994', 'RUN_TERMINAL')
    + encode({ ...fixtures.event, cursor: '9007199254740995', kind: 'MESSAGE', text: null }, '9007199254740995', 'MESSAGE'));
  await session.connect({ signal: new AbortController().signal, isCurrent: () => true, onEvent: (event) => { events.push(event.kind); } });
  expect(events).toEqual(['STREAM_DELTA', 'RUN_TERMINAL', 'MESSAGE']);
  expect(session.cursor()).toBe('9007199254740995');
});
it('does not open an old conversation under a replaced session or cancel a Run on local abort', async () => {
  const session = createImStreamSession('61'); let calls = 0;
  vi.stubGlobal('fetch', () => { calls++; throw new Error('must not fetch'); });
  const controller = new AbortController(); controller.abort();
  await expect(session.connect({ signal: controller.signal, isCurrent: () => true, onEvent: () => {} })).rejects.toThrow();
  replaceAuthSession({ accessToken: 'other', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  await expect(session.connect({ signal: new AbortController().signal, isCurrent: () => true, onEvent: () => {} })).rejects.toThrow();
  expect(calls).toBe(0);
});

it('closes a silent connection after missed heartbeats and resumes from the last applied cursor', async () => {
  vi.useFakeTimers();
  const controller = new AbortController();
  let body!: ReadableStreamDefaultController<Uint8Array>;
  let cancelled = false;
  vi.stubGlobal('fetch', async () => new Response(new ReadableStream({
    start(value) { body = value; }, cancel() { cancelled = true; }
  }), { headers: { 'Content-Type': 'text/event-stream' } }));
  const session = createImStreamSession('61');
  let failure: unknown;
  const running = session.connect({ signal: controller.signal, isCurrent: () => true, onEvent: () => {} })
    .catch(error => { failure = error; });
  try {
    await vi.advanceTimersByTimeAsync(0);
    body.enqueue(new TextEncoder().encode(encode({}, id, 'heartbeat')));
    await vi.advanceTimersByTimeAsync(29_000);
    expect(failure).toBeUndefined();
    body.enqueue(new TextEncoder().encode(encode({}, id, 'heartbeat')));
    await vi.advanceTimersByTimeAsync(29_000);
    expect(failure).toBeUndefined();
    await vi.advanceTimersByTimeAsync(1_000);
    expect(failure).toMatchObject({ code: 'IM_STREAM_HEARTBEAT_TIMEOUT' });
    expect(cancelled).toBe(true);
    expect(controller.signal.aborted).toBe(false);
    expect(session.cursor()).toBe(id);
    serve(encode({ ...fixtures.event, cursor: '9007199254740994' }, '9007199254740994'));
    const events: string[] = [];
    await session.connect({ signal: controller.signal, isCurrent: () => true, onEvent: event => { events.push(event.cursor); } });
    expect(events).toEqual(['9007199254740994']);
  } finally {
    controller.abort(); await running; vi.useRealTimers();
  }
});

it('rejects frames missing the current authority projection', async () => {
  const incomplete: Record<string, unknown> = { ...fixtures.event };
  delete incomplete.authority;
  serve(encode(incomplete));
  const applied = vi.fn();
  await expect(createImStreamSession('61').connect({ signal: new AbortController().signal, isCurrent: () => true, onEvent: applied })).rejects.toThrow();
  expect(applied).not.toHaveBeenCalled();
});
