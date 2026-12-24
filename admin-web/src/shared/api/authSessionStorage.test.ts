import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  acquireAuthRefreshLock,
  clearAuthSession,
  configureAuthSessionStorage,
  getAuthSession,
  getAuthRefreshLock,
  replaceAuthSession,
  refreshAuthSessionToken,
  subscribeAuthSession
} from './authSessionStorage';

describe('authSessionStorage', () => {
  afterEach(() => {
    clearAuthSession();
    configureAuthSessionStorage({ namespace: 'saasforge.admin' });
    window.localStorage.clear();
    vi.restoreAllMocks();
  });

  it('isolates in-memory sessions from stored credentials and storage events even for the same namespace', () => {
    const tokens = { accessToken: 'local', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'demo', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '1' };
    const original = replaceAuthSession(tokens);
    const before = { ...window.localStorage };
    configureAuthSessionStorage({ namespace: 'saasforge.admin', storage: 'memory' });
    expect(getAuthSession()).toBeNull();
    const listener = vi.fn();
    const unsubscribe = subscribeAuthSession(listener);
    const demo = replaceAuthSession({ ...tokens, sessionId: '2' });
    expect(getAuthSession()).toEqual(demo);
    expect(listener).toHaveBeenCalledWith(demo);
    window.dispatchEvent(new StorageEvent('storage', { key: 'saasforge.admin.authSession' }));
    expect(listener).toHaveBeenCalledTimes(1);
    clearAuthSession();
    expect(listener).toHaveBeenLastCalledWith(null);
    unsubscribe();
    expect({ ...window.localStorage }).toEqual(before);
    configureAuthSessionStorage({ namespace: 'saasforge.admin' });
    expect(getAuthSession()).toEqual(original);
  });

  it('clears credentials and refresh locks even when revision persistence fails', () => {
    replaceAuthSession({ accessToken: 'old-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'old-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    acquireAuthRefreshLock(getAuthSession()!.version, 15000);
    const original = window.localStorage.setItem;
    const spy = vi.spyOn(window.localStorage, 'setItem').mockImplementation(function(key: string, value: string) {
      if (key.endsWith('.authSessionRevision')) throw new DOMException('full', 'QuotaExceededError');
      original.call(window.localStorage, key, value);
    });
    try {
      expect(() => clearAuthSession()).not.toThrow();
      expect(getAuthSession()).toBeNull(); expect(getAuthRefreshLock()).toBeNull();
      expect(window.localStorage.getItem('saasforge.admin.authSession')).toBeNull();
    } finally { spy.mockRestore(); }
  });

  it('still discards the credential after an unauthorized refresh when revision writes are unavailable', async () => {
    replaceAuthSession({ accessToken: 'expired', accessTokenExpiresAt: '2000-01-01T00:00:00Z', refreshToken: 'refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    const original = window.localStorage.setItem;
    const spy = vi.spyOn(window.localStorage, 'setItem').mockImplementation((key, value) => {
      if (key.endsWith('.authSessionRevision')) throw new DOMException('full', 'QuotaExceededError');
      original.call(window.localStorage, key, value);
    });
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: false, status: 401, json: async () => ({ success: false, code: 'AUTH_TOKEN_INVALID', message: 'expired' }) }));
    try {
      const { requestJson } = await import('./httpClient');
      await expect(requestJson('/iam/roles')).rejects.toThrow();
      expect(getAuthSession()).toBeNull(); expect(getAuthRefreshLock()).toBeNull();
    } finally { spy.mockRestore(); vi.unstubAllGlobals(); }
  });

  it('stores one browser-wide session with expiry and changes its version when the identity changes', () => {
    vi.spyOn(crypto, 'randomUUID')
      .mockReturnValueOnce('00000000-0000-4000-8000-000000000001')
      .mockReturnValueOnce('00000000-0000-4000-8000-000000000002');

    const first = replaceAuthSession({ accessToken: 'token-1', accessTokenExpiresAt: '2026-07-09T10:00:00Z', refreshToken: 'refresh-token-1', refreshTokenExpiresAt: '2026-08-09T10:00:00Z', sessionId: '9001' });
    const second = replaceAuthSession({ accessToken: 'token-2', accessTokenExpiresAt: '2026-07-09T12:00:00Z', refreshToken: 'refresh-token-2', refreshTokenExpiresAt: '2026-08-09T12:00:00Z', sessionId: '9002' });

    expect(first.version).not.toBe(second.version);
    expect(getAuthSession()).toEqual(second);
    expect(window.localStorage.getItem('saasforge.admin.authSession')).toContain('token-2');
    expect(window.localStorage.getItem('saasforge.admin.authSession')).toContain('refresh-token-2');
    expect(window.localStorage.getItem('saasforge.admin.authSession')).toContain('2026-07-09T12:00:00Z');
  });

  it('updates a refreshed token without changing the identity version', () => {
    vi.spyOn(crypto, 'randomUUID')
      .mockReturnValueOnce('00000000-0000-4000-8000-000000000001');
    const first = replaceAuthSession({ accessToken: 'token-1', accessTokenExpiresAt: '2026-07-09T10:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const refreshed = refreshAuthSessionToken({ accessToken: 'token-2', accessTokenExpiresAt: '2026-07-09T12:00:00Z', refreshToken: 'refresh-token-2', refreshTokenExpiresAt: '2026-08-09T12:00:00Z', sessionId: '9001' });

    expect(refreshed).toEqual({ accessToken: 'token-2', accessTokenExpiresAt: '2026-07-09T12:00:00Z', refreshToken: 'refresh-token-2', refreshTokenExpiresAt: '2026-08-09T12:00:00Z', sessionId: '9001', version: first.version });
    expect(getAuthSession()).toEqual(refreshed);
  });

  it('uses a short browser-wide lock for refresh rotation', () => {
    vi.spyOn(crypto, 'randomUUID')
      .mockReturnValueOnce('00000000-0000-4000-8000-000000000101')
      .mockReturnValueOnce('00000000-0000-4000-8000-000000000102');

    const release = acquireAuthRefreshLock('version-1', 15_000);

    expect(release).toEqual(expect.any(Function));
    expect(acquireAuthRefreshLock('version-1', 15_000)).toBeNull();
    expect(getAuthRefreshLock()).toEqual(expect.objectContaining({
      ownerId: '00000000-0000-4000-8000-000000000101',
      sessionVersion: 'version-1'
    }));

    release?.();
    expect(getAuthRefreshLock()).toBeNull();
  });

  it('reads authoritative storage for late broadcast and storage notifications including after logout', () => {
    const token = { accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' };
    const old = replaceAuthSession(token);
    const next = replaceAuthSession({ ...token, sessionId: '9002' });
    const key = 'saasforge.admin.authSession';
    const channel = new BroadcastChannel(key);
    const listener = vi.fn();
    const unsubscribe = subscribeAuthSession(listener);
    try {
      channel.postMessage(old);
      expect(listener).toHaveBeenLastCalledWith(next);
      expect(getAuthSession()).toEqual(next);
      window.dispatchEvent(new StorageEvent('storage', { key, newValue: JSON.stringify(old) }));
      expect(listener).toHaveBeenLastCalledWith(next);
      clearAuthSession();
      channel.postMessage(old);
      expect(listener).toHaveBeenLastCalledWith(null);
      expect(getAuthSession()).toBeNull();
    } finally {
      unsubscribe();
      channel.close();
    }
  });

  it('adopts a session written by another tab through the storage fallback', () => {
    const listener = vi.fn();
    const unsubscribe = subscribeAuthSession(listener);
    const session = { accessToken: 'token-2', version: 'version-2', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' };

    window.localStorage.setItem('saasforge.admin.authSession', JSON.stringify(session));
    window.dispatchEvent(new StorageEvent('storage', {
      key: 'saasforge.admin.authSession',
      newValue: JSON.stringify(session)
    }));

    expect(listener).toHaveBeenCalledWith(session);
    unsubscribe();
  });
});
