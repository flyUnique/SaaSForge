import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, replaceAuthSession, refreshAuthSessionToken } from './authSessionStorage';
import { ApiError, pauseAuthenticatedRequests, requestEventStream, StaleAuthSessionError } from './httpClient';

const session = (accessToken: string) => ({ accessToken, refreshToken: `${accessToken}-refresh`, accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
const json = (data: unknown, status = 200) => new Response(JSON.stringify({ success: status === 200, data: data && typeof data === 'object' && 'accessToken' in data ? { status: 'AUTHENTICATED', tokenType: 'Bearer', ...data } : data, code: 'AUTH_UNAUTHORIZED' }), { status });
const encode = (text: string) => new TextEncoder().encode(text);
function stream() {
  let controller!: ReadableStreamDefaultController<Uint8Array>;
  const cancelled = vi.fn();
  const response = new Response(new ReadableStream<Uint8Array>({ start(value) { controller = value; }, cancel: cancelled }),
    { headers: { 'Content-Type': 'text/event-stream;charset=UTF-8' } });
  return { response, controller, cancelled };
}

describe('authenticated SSE transport', () => {
  afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
  it('refreshes only before acceptance, parses split UTF-8/CRLF frames, and carries heartbeat cursors', async () => {
    replaceAuthSession(session('A'));
    const source = stream();
    const calls: { url: string; init: RequestInit }[] = [];
    vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
      calls.push({ url, init });
      if (url.endsWith('/auth/refresh')) return json(session('rotated'));
      return calls.length === 1 ? json(null, 401) : source.response;
    });
    const events: { id: string; event: string; data: string }[] = [];
    const operation = requestEventStream('/im/conversations/1/stream', (event) => { events.push(event); }, { lastEventId: '9007199254740993' });
    await vi.waitFor(() => expect(calls).toHaveLength(3));
    const bytes = encode(': comment\r\nid: 9007199254740994\r\nevent: STREAM_DELTA\r\ndata: {"text":"你好"}\r\n\r\nid: 9007199254740995\nevent: heartbeat\ndata: {}\n\n');
    for (const byte of bytes) source.controller.enqueue(new Uint8Array([byte]));
    source.controller.close();
    await operation;
    expect(events).toEqual([
      { id: '9007199254740994', event: 'STREAM_DELTA', data: '{"text":"你好"}' },
      { id: '9007199254740995', event: 'heartbeat', data: '{}' }
    ]);
    expect(new Headers(calls[2].init.headers).get('Last-Event-ID')).toBe('9007199254740993');
    expect(new Headers(calls[2].init.headers).get('Authorization')).toBe('Bearer rotated');
    expect(calls.every((call) => !call.url.includes('token'))).toBe(true);
  });
  it('drops buffered old-session events and closes the reader without reconnect or Run cancellation', async () => {
    replaceAuthSession(session('A'));
    const source = stream();
    const fetcher = vi.fn().mockResolvedValue(source.response);
    vi.stubGlobal('fetch', fetcher);
    const seen: string[] = [];
    const operation = requestEventStream('/im/conversations/1/stream', (event) => {
      seen.push(event.id);
      replaceAuthSession(session('B'));
    });
    source.controller.enqueue(encode('id: 1\ndata: {}\n\nid: 2\ndata: {}\n\n'));
    await expect(operation).rejects.toBeInstanceOf(StaleAuthSessionError);
    expect(seen).toEqual(['1']);
    expect(source.cancelled).toHaveBeenCalledOnce();
    expect(fetcher).toHaveBeenCalledOnce();
  });
  it('preserves local abort and closes an idle stream without invoking cancel APIs', async () => {
    const source = stream();
    const fetcher = vi.fn().mockResolvedValue(source.response);
    vi.stubGlobal('fetch', fetcher);
    const controller = new AbortController();
    const operation = requestEventStream('/im/conversations/1/stream', () => undefined, { signal: controller.signal });
    await vi.waitFor(() => expect(source.response.body?.locked).toBe(true));
    controller.abort();
    await expect(operation).rejects.toMatchObject({ name: 'AbortError' });
    expect(source.cancelled).toHaveBeenCalledOnce();
    expect(fetcher).toHaveBeenCalledOnce();
  });
  it('never retries an accepted interrupted body and lets the caller resume from its last applied cursor', async () => {
    const source = stream();
    const next = stream();
    const fetcher = vi.fn().mockResolvedValueOnce(source.response).mockResolvedValueOnce(next.response);
    vi.stubGlobal('fetch', fetcher);
    let applied = '0';
    const operation = requestEventStream('/im/conversations/1/stream', (event) => { applied = event.id; });
    source.controller.enqueue(encode('id: 12\ndata: {}\n\nid: 13\ndata: {'));
    await vi.waitFor(() => expect(applied).toBe('12'));
    source.controller.error(new Error('transport interrupted'));
    await expect(operation).rejects.toMatchObject({ kind: 'network' });
    expect(fetcher).toHaveBeenCalledOnce();
    const resumed = requestEventStream('/im/conversations/1/stream', (event) => { applied = event.id; }, { lastEventId: applied });
    next.controller.close();
    await resumed;
    expect(new Headers(fetcher.mock.calls[1][1].headers).get('Last-Event-ID')).toBe('12');
  });
  it('rejects stale pre-acceptance 401 without refreshing the replacement session', async () => {
    replaceAuthSession(session('A'));
    let resolve!: (response: Response) => void;
    const fetcher = vi.fn(() => new Promise<Response>((done) => { resolve = done; }));
    vi.stubGlobal('fetch', fetcher);
    const operation = requestEventStream('/im/conversations/1/stream', () => undefined);
    replaceAuthSession(session('B'));
    resolve(json(null, 401));
    await expect(operation).rejects.toBeInstanceOf(StaleAuthSessionError);
    expect(fetcher).toHaveBeenCalledOnce();
  });
  it('honors the shared pause and rejects non-SSE responses without reading them as events', async () => {
    const fetcher = vi.fn().mockResolvedValue(json({}));
    vi.stubGlobal('fetch', fetcher);
    const resume = pauseAuthenticatedRequests();
    const operation = requestEventStream('/im/conversations/1/stream', () => undefined);
    expect(fetcher).not.toHaveBeenCalled();
    resume();
    await expect(operation).rejects.toBeInstanceOf(ApiError);
  });
  it('releases an accepted body even when the session changes before a reader is acquired', async () => {
    replaceAuthSession(session('A'));
    const source = stream();
    vi.stubGlobal('fetch', async () => {
      replaceAuthSession(session('B'));
      return source.response;
    });
    await expect(requestEventStream('/im/conversations/1/stream', () => undefined))
      .rejects.toBeInstanceOf(StaleAuthSessionError);
    expect(source.cancelled).toHaveBeenCalledOnce();
  });
  it('preserves a rejected refresh as an auth error so callers stop reconnecting and require login', async () => {
    replaceAuthSession(session('A'));
    const fetcher = vi.fn(async () => json(null, 401));
    vi.stubGlobal('fetch', fetcher);
    await expect(requestEventStream('/im/conversations/1/stream', () => undefined))
      .rejects.toMatchObject({ kind: 'auth', status: 401 });
    expect(fetcher).toHaveBeenCalledTimes(2);
  });

  it('keeps a same-session token rotation alive, then closes an idle stream on logout', async () => {
    replaceAuthSession(session('A'));
    const source = stream();
    const seen: string[] = [];
    const fetcher = vi.fn().mockResolvedValue(source.response);
    vi.stubGlobal('fetch', fetcher);
    const operation = requestEventStream('/im/conversations/1/stream', (event) => { seen.push(event.id); });
    await vi.waitFor(() => expect(source.response.body?.locked).toBe(true));
    refreshAuthSessionToken(session('rotated'));
    source.controller.enqueue(encode('id: 1\ndata: {}\n\n'));
    await vi.waitFor(() => expect(seen).toEqual(['1']));
    clearAuthSession();
    await expect(operation).rejects.toBeInstanceOf(StaleAuthSessionError);
    expect(source.cancelled).toHaveBeenCalledOnce();
    expect(fetcher).toHaveBeenCalledOnce();
  });
  it('preserves permission denial without refresh or reconnect', async () => {
    const fetcher = vi.fn(async () => json(null, 403));
    vi.stubGlobal('fetch', fetcher);
    await expect(requestEventStream('/im/conversations/1/stream', () => undefined))
      .rejects.toMatchObject({ kind: 'permission', status: 403 });
    expect(fetcher).toHaveBeenCalledOnce();
  });

});
