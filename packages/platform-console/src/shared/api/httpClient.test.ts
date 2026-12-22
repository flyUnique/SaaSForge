import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  clearAuthSession,
  configureAuthSessionStorage,
  getAuthSession,
  replaceAuthSession,
  setAuthSession
} from './authSessionStorage';
import {
  ApiError,
  pauseAuthenticatedRequests,
  requestBlob,
  requestJson,
  StaleAuthSessionError
} from './httpClient';

describe('platform httpClient', () => {
  it.each([['unwrapped data'], { data: [] }, { success: true }])('rejects incomplete or alternate JSON envelopes %s', async payload => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true, json: async () => payload }));
    await expect(requestJson('/iam/roles')).rejects.toThrow();
  });
  afterEach(() => {
    clearAuthSession();
    configureAuthSessionStorage({ namespace: 'saasforge.admin' });
    window.localStorage.clear();
    vi.unstubAllGlobals();
  });

  it('normalizes caller JSON content type to a single header', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: {}
      })
    });
    vi.stubGlobal('fetch', fetchMock);

    await requestJson('/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        account: 'admin',
        password: 'Admin@123456'
      })
    });

    const headers = fetchMock.mock.calls[0][1].headers;
    expect(headers).toHaveProperty('Content-Type', 'application/json');
    expect(headers).not.toHaveProperty('content-type');
  });

  it('uses the configured host auth session namespace for protected platform requests', async () => {
    window.localStorage.setItem('saasforge.sample-app.authSession', JSON.stringify({ accessToken: 'sample-app-access-token', version: 'session-version', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }));
    configureAuthSessionStorage({ namespace: 'saasforge.sample-app' });
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: []
      })
    });
    vi.stubGlobal('fetch', fetchMock);

    await requestJson('/scheduled-tasks/definitions');

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/scheduled-tasks/definitions',
      expect.objectContaining({
        headers: expect.objectContaining({
          Authorization: 'Bearer sample-app-access-token'
        })
      })
    );
  });

  it('clears the local session when refresh token is rejected after an unauthorized response', async () => {
    const fetchMock = vi.fn((url: string, init?: RequestInit) => {
      void init;
      if (url.endsWith('/auth/refresh')) {
        return Promise.resolve({
          ok: false,
          status: 401,
          json: async () => ({ success: false, code: 'AUTH_REFRESH_FAILED', message: 'refresh token invalid' })
        });
      }
      return Promise.resolve({
        ok: false,
        status: 401,
        json: async () => ({ success: false, code: 'AUTH_UNAUTHORIZED', message: 'unauthorized' })
      });
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-07-09T12:00:00Z', refreshToken: 'refresh-token', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(requestJson('/iam/roles')).rejects.toEqual(expect.objectContaining<Partial<ApiError>>({
      kind: 'auth',
      status: 401,
      code: 'AUTH_REFRESH_FAILED',
      message: 'refresh token invalid'
    }));

    expect(getAuthSession()).toBeNull();
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/iam/roles',
      '/api/v1/auth/refresh'
    ]);
  });
});


function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((done) => { resolve = done; });
  return { promise, resolve };
}
function session(token: string) {
  return { accessToken: token, refreshToken: `${token}-refresh`, accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' };
}
function jsonResponse(data: unknown, status = 200) {
  return new Response(JSON.stringify(status === 200 ? { success: true, data: data && typeof data === 'object' && 'accessToken' in data ? { status: 'AUTHENTICATED', tokenType: 'Bearer', ...data } : data } : {
    success: false, code: 'AUTH_UNAUTHORIZED', message: 'unauthorized'
  }), { status, headers: { 'Content-Type': 'application/json' } });
}

describe('authenticated request lifetime', () => {
  afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
  it.each(['json', 'blob'] as const)('discards old-session %s 401 without refreshing or replaying under the replacement', async (kind) => {
    const response = deferred<Response>();
    const calls: string[] = [];
    vi.stubGlobal('fetch', async (url: string) => {
      calls.push(url);
      if (calls.length === 1) return response.promise;
      return jsonResponse({ ...session('rotated'), expiresAt: '2099-01-01T00:00:00Z' });
    });
    replaceAuthSession(session('A'));
    const operation = kind === 'json' ? requestJson('/im/conversations', { method: 'POST', body: '{"key":"same"}' })
      : requestBlob('/files/export');
    replaceAuthSession(session('B'));
    response.resolve(jsonResponse(null, 401));
    await expect(operation).rejects.toBeInstanceOf(StaleAuthSessionError);
    expect(calls).toHaveLength(1);
    expect(getAuthSession()?.accessToken).toBe('B');
  });
  it('rejects a paused operation after session replacement without issuing it in the new session', async () => {
    replaceAuthSession(session('A'));
    const fetcher = vi.fn().mockResolvedValue(jsonResponse({}));
    vi.stubGlobal('fetch', fetcher);
    const resume = pauseAuthenticatedRequests();
    const operation = requestJson('/im/conversations', { method: 'POST' });
    replaceAuthSession(session('B'));
    resume();
    await expect(operation).rejects.toBeInstanceOf(StaleAuthSessionError);
    expect(fetcher).not.toHaveBeenCalled();
  });
  it('preserves deliberate abort while paused and never starts the request after resume', async () => {
    const controller = new AbortController();
    const fetcher = vi.fn().mockResolvedValue(jsonResponse({}));
    vi.stubGlobal('fetch', fetcher);
    const resume = pauseAuthenticatedRequests();
    const operation = requestJson('/im/conversations', { signal: controller.signal });
    controller.abort();
    resume();
    await expect(operation).rejects.toMatchObject({ name: 'AbortError' });
    expect(fetcher).not.toHaveBeenCalled();
  });
  it('retries once with the identical write after same-session 401 and token refresh', async () => {
    replaceAuthSession(session('A'));
    const calls: { url: string; init: RequestInit }[] = [];
    vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
      calls.push({ url, init });
      if (url.endsWith('/auth/refresh')) return jsonResponse(session('rotated'));
      return calls.length === 1 ? jsonResponse(null, 401) : jsonResponse({ accepted: true });
    });
    const body = '{"operationKey":"same","text":"original"}';
    await expect(requestJson('/im/conversations', { method: 'POST', body })).resolves.toEqual({ accepted: true });
    expect(calls.map((call) => call.url)).toEqual(['/api/v1/im/conversations', '/api/v1/auth/refresh', '/api/v1/im/conversations']);
    expect(calls[0].init.body).toBe(body);
    expect(calls[2].init.body).toBe(body);
    expect(new Headers(calls[2].init.headers).get('Authorization')).toBe('Bearer rotated');
  });
});

describe('refresh wait boundaries', () => {
  afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
  it('shares one blocking refresh for concurrent same-session requests', async () => {
    replaceAuthSession({ ...session('A'), accessTokenExpiresAt: '2000-01-01T00:00:00Z' });
    const refresh = deferred<Response>();
    const fetcher = vi.fn(async (url: string) => url.endsWith('/auth/refresh') ? refresh.promise : jsonResponse({ ok: true }));
    vi.stubGlobal('fetch', fetcher);
    const first = requestJson('/im/availability');
    const second = requestBlob('/files/export');
    await vi.waitFor(() => expect(fetcher).toHaveBeenCalledOnce());
    refresh.resolve(jsonResponse(session('rotated')));
    await Promise.all([first, second]);
    expect(fetcher.mock.calls.filter(([url]) => url.endsWith('/auth/refresh'))).toHaveLength(1);
    expect(fetcher).toHaveBeenCalledTimes(3);
  });
  it('does not submit a paused original write when its blocking refresh finishes after replacement', async () => {
    replaceAuthSession({ ...session('A'), accessTokenExpiresAt: '2000-01-01T00:00:00Z' });
    const refresh = deferred<Response>();
    const fetcher = vi.fn().mockReturnValue(refresh.promise);
    vi.stubGlobal('fetch', fetcher);
    const operation = requestJson('/im/conversations', { method: 'POST', body: '{"messageKey":"original"}' });
    await vi.waitFor(() => expect(fetcher).toHaveBeenCalledOnce());
    replaceAuthSession(session('B'));
    refresh.resolve(jsonResponse(session('rotated')));
    await expect(operation).rejects.toBeInstanceOf(StaleAuthSessionError);
    expect(fetcher).toHaveBeenCalledOnce();
    expect(getAuthSession()?.accessToken).toBe('B');
  });
  it('cancels only the waiting caller while the shared refresh still serves another caller', async () => {
    replaceAuthSession({ ...session('A'), accessTokenExpiresAt: '2000-01-01T00:00:00Z' });
    const refresh = deferred<Response>();
    const fetcher = vi.fn(async (url: string) => url.endsWith('/auth/refresh') ? refresh.promise : jsonResponse({ ok: true }));
    vi.stubGlobal('fetch', fetcher);
    const controller = new AbortController();
    const first = requestJson('/im/conversations', { method: 'POST', signal: controller.signal });
    const second = requestJson('/im/availability');
    await vi.waitFor(() => expect(fetcher).toHaveBeenCalledOnce());
    controller.abort();
    await expect(first).rejects.toMatchObject({ name: 'AbortError' });
    refresh.resolve(jsonResponse(session('rotated')));
    await expect(second).resolves.toEqual({ ok: true });
    expect(fetcher.mock.calls.map(([url]) => url)).toEqual(['/api/v1/auth/refresh', '/api/v1/im/availability']);
  });
});


describe('nested auth request pauses', () => {
  afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
  it('keeps requests paused until every owner resumes, ignoring duplicate resumes', async () => {
    const fetcher = vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data: {} }) });
    vi.stubGlobal('fetch', fetcher);
    const first = pauseAuthenticatedRequests();
    const second = pauseAuthenticatedRequests();
    const pending = requestJson('/im/availability');
    try {
      first(); first();
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(fetcher).not.toHaveBeenCalled();
    } finally { second(); }
    await pending;
    expect(fetcher).toHaveBeenCalledOnce();
  });
});
