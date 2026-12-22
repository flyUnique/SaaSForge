import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, getAuthSession, replaceAuthSession, setAuthSession } from './authSessionStorage';
import { ApiError, pauseAuthenticatedRequests, requestJson, StaleAuthSessionError } from './httpClient';

const REMOVED_TENANT_HEADER = ['X', 'Tenant-Id'].join('-');

describe('httpClient', () => {
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  it('sends only the bearer token to authenticated admin requests', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: []
      })
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await requestJson('/iam/roles');

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/iam/roles',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(fetchMock.mock.calls[0][1].headers).not.toHaveProperty(REMOVED_TENANT_HEADER);
  });

  it('does not send stale authentication or tenant headers to login', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: {}
      })
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await requestJson('/auth/login', {
      method: 'POST',
      body: JSON.stringify({
        account: 'admin',
        password: 'Admin@123456'
      })
    });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/v1/auth/login');
    expect(init.headers).not.toHaveProperty('Authorization');
    expect(init.headers).not.toHaveProperty(REMOVED_TENANT_HEADER);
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

  it('does not send authentication to public share links', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: {}
      })
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await requestJson('/public/share-links/token-123/bi-dashboard');

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/v1/public/share-links/token-123/bi-dashboard');
    expect(init.headers).not.toHaveProperty('Authorization');
    expect(init.headers).not.toHaveProperty(REMOVED_TENANT_HEADER);
  });

  it('sends authentication without a tenant header to the current user endpoint', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: {}
      })
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await requestJson('/auth/me');

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/auth/me',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(fetchMock.mock.calls[0][1].headers).not.toHaveProperty(REMOVED_TENANT_HEADER);
  });

  it('discards a response that started under an older auth session', async () => {
    let resolveFetch!: (value: unknown) => void;
    vi.stubGlobal('fetch', vi.fn().mockReturnValue(new Promise((resolve) => {
      resolveFetch = resolve;
    })));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const request = requestJson('/iam/roles');
    replaceAuthSession({ accessToken: 'new-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    resolveFetch({ ok: true, json: async () => ({ success: true, data: [] }) });

    await expect(request).rejects.toBeInstanceOf(StaleAuthSessionError);
  });

  it('holds new authenticated requests while tenant state is being replaced', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({ success: true, data: [] })
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const resume = pauseAuthenticatedRequests();
    const request = requestJson('/iam/roles');
    await Promise.resolve();
    expect(fetchMock).not.toHaveBeenCalled();

    resume();
    await request;
    expect(fetchMock).toHaveBeenCalledOnce();
  });

  it('preserves backend business code and message for non-success status responses', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: false,
      status: 409,
      json: async () => ({
        success: false,
        code: 'BILLING_COUPON_DELETE_FORBIDDEN',
        message: 'coupon template has issuance history and can only be taken off shelf',
        details: {
          fieldErrors: [{ field: 'couponName', code: 'REQUIRED' }]
        }
      })
    }));
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(requestJson('/billing/coupon-templates/1001', { method: 'DELETE' }))
      .rejects.toEqual(expect.objectContaining<Partial<ApiError>>({
        kind: 'validation',
        status: 409,
        code: 'BILLING_COUPON_DELETE_FORBIDDEN',
        message: 'coupon template has issuance history and can only be taken off shelf',
        details: {
          fieldErrors: [{ field: 'couponName', code: 'REQUIRED' }]
        }
      }));
  });

  it('starts a background refresh for an expiring token without delaying the business request', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-07-09T09:56:00Z'));
    let resolveRefresh!: (value: unknown) => void;
    const refreshResponse = new Promise((resolve) => {
      resolveRefresh = resolve;
    });
    const fetchMock = vi.fn((url: string, init?: RequestInit) => {
      void init;
      if (url.endsWith('/auth/refresh')) {
        return refreshResponse;
      }
      return Promise.resolve({
        ok: true,
        json: async () => ({ success: true, data: [] })
      });
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'expiring-token', accessTokenExpiresAt: '2026-07-09T10:00:00Z', refreshToken: 'refresh-token', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await requestJson('/iam/roles');

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/iam/roles',
      '/api/v1/auth/refresh'
    ]);
    expect(fetchMock.mock.calls[0]![1]!.headers).toEqual(expect.objectContaining({
      Authorization: 'Bearer expiring-token'
    }));
    expect(fetchMock.mock.calls[1]![1]!.headers).not.toHaveProperty('Authorization');
    expect(fetchMock.mock.calls[1]![1]!.body).toBe(JSON.stringify({
      refreshToken: 'refresh-token',
      clientCode: 'platform-admin-web'
    }));

    resolveRefresh({
      ok: true,
      json: async () => ({
        success: true,
        data: authenticatedResponse('fresh-token', 'fresh-refresh-token', '2026-07-09T12:00:00Z')
      })
    });
    await flushPromises();

    expect(getAuthSession()).toEqual(expect.objectContaining({ accessToken: 'fresh-token', accessTokenExpiresAt: '2026-07-09T12:00:00Z', refreshToken: 'fresh-refresh-token', refreshTokenExpiresAt: '2026-08-09T12:00:00Z', sessionId: '9001' }));
  });

  it('waits for one refresh across concurrent requests when the access token is expired', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-07-09T10:01:00Z'));
    let resolveRefresh!: (value: unknown) => void;
    const refreshResponse = new Promise((resolve) => {
      resolveRefresh = resolve;
    });
    const fetchMock = vi.fn((url: string, init?: RequestInit) => {
      void init;
      if (url.endsWith('/auth/refresh')) {
        return refreshResponse;
      }
      return Promise.resolve({
        ok: true,
        json: async () => ({ success: true, data: [] })
      });
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'expired-token', accessTokenExpiresAt: '2026-07-09T10:00:00Z', refreshToken: 'refresh-token', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const first = requestJson('/iam/roles');
    const second = requestJson('/iam/permissions');
    await Promise.resolve();
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toBe('/api/v1/auth/refresh');

    resolveRefresh({
      ok: true,
      json: async () => ({
        success: true,
        data: authenticatedResponse('fresh-token', 'fresh-refresh-token', '2026-07-09T12:00:00Z')
      })
    });
    await Promise.all([first, second]);

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/auth/refresh',
      '/api/v1/iam/roles',
      '/api/v1/iam/permissions'
    ]);
    expect(fetchMock.mock.calls[1]![1]!.headers).toEqual(expect.objectContaining({
      Authorization: 'Bearer fresh-token'
    }));
    expect(fetchMock.mock.calls[2]![1]!.headers).toEqual(expect.objectContaining({
      Authorization: 'Bearer fresh-token'
    }));
  });

  it('refreshes after one unauthorized response and retries the business request once', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-07-09T09:00:00Z'));
    const fetchMock = vi.fn((url: string, init?: RequestInit) => {
      void init;
      if (url.endsWith('/auth/refresh')) {
        return Promise.resolve({
          ok: true,
          json: async () => ({
            success: true,
            data: authenticatedResponse('fresh-token', 'fresh-refresh-token', '2026-07-09T12:00:00Z')
          })
        });
      }
      if (fetchMock.mock.calls.filter(([calledUrl]) => calledUrl === '/api/v1/iam/roles').length === 1) {
        return Promise.resolve({
          ok: false,
          status: 401,
          json: async () => ({ success: false, code: 'AUTH_UNAUTHORIZED', message: 'unauthorized' })
        });
      }
      return Promise.resolve({
        ok: true,
        json: async () => ({ success: true, data: ['ok'] })
      });
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2026-07-09T12:00:00Z', refreshToken: 'refresh-token', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(requestJson('/iam/roles')).resolves.toEqual(['ok']);

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/iam/roles',
      '/api/v1/auth/refresh',
      '/api/v1/iam/roles'
    ]);
    expect(fetchMock.mock.calls[0]![1]!.headers).toEqual(expect.objectContaining({
      Authorization: 'Bearer access-token'
    }));
    expect(fetchMock.mock.calls[1]![1]!.body).toBe(JSON.stringify({
      refreshToken: 'refresh-token',
      clientCode: 'platform-admin-web'
    }));
    expect(fetchMock.mock.calls[1]![1]!.headers).not.toHaveProperty('Authorization');
    expect(fetchMock.mock.calls[2]![1]!.headers).toEqual(expect.objectContaining({
      Authorization: 'Bearer fresh-token'
    }));
    expect(getAuthSession()).toEqual(expect.objectContaining({ accessToken: 'fresh-token', refreshToken: 'fresh-refresh-token', accessTokenExpiresAt: '2026-07-09T12:00:00Z', refreshTokenExpiresAt: '2026-08-09T12:00:00Z', sessionId: '9001' }));
  });

  it('clears the local session when refresh token is rejected after an unauthorized response', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-07-09T09:00:00Z'));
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
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2026-07-09T12:00:00Z', refreshToken: 'refresh-token', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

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

function authenticatedResponse(accessToken: string, refreshToken: string, expiresAt: string) {
  return { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken, accessTokenExpiresAt: expiresAt, refreshToken, refreshTokenExpiresAt: '2026-08-09T12:00:00Z', sessionId: '9001', tenant: { tenantId: 'tenant-platform', tenantCode: 'platform-default', tenantType: 'PLATFORM', tenantName: '默认平台租户', tenantVersion: "1" }, principal: { principalType: 'SYS_USER' as const, principalId: 'user-1', displayName: 'Admin', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], orgIds: [], positionIds: [], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, dataScopes: [], primaryOrgId: null, traceId: null, authMethod: 'BEARER' as const };
}

async function flushPromises() {
  for (let index = 0; index < 5; index += 1) {
    await Promise.resolve();
  }
}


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
