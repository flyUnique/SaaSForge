import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { ApiError } from './httpClient';
import {
  changeOwnPassword,
  completeTenantSelection,
  fetchAuthMe,
  fetchAvailableTenants,
  loginAdmin,
  switchTenant
} from './authApi';

describe('authApi', () => {
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('logs in with account, password, and the configured client code', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'access-token', accessTokenExpiresAt: '2026-07-09T10:00:00Z', refreshToken: 'refresh-token', refreshTokenExpiresAt: '2026-08-09T10:00:00Z', sessionId: '9001' }
      })
    });
    vi.stubGlobal('fetch', fetchMock);

    const result = await loginAdmin({ account: 'admin', password: 'Admin@123456' });

    expect(result.status).toBe('AUTHENTICATED');
    if (result.status === 'AUTHENTICATED') {
      expect(result.session).toEqual({ accessToken: 'access-token', accessTokenExpiresAt: '2026-07-09T10:00:00Z', refreshToken: 'refresh-token', refreshTokenExpiresAt: '2026-08-09T10:00:00Z', sessionId: '9001' });
      expect('me' in result.session).toBe(false);
    }

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/auth/login',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({
          account: 'admin',
          password: 'Admin@123456',
          clientCode: 'platform-admin-web'
        })
      })
    );
  });

  it('returns tenant selection state without creating a business session', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: { status: 'TENANT_SELECTION_REQUIRED', selectionToken: 'selection-token', tenants: [
            { tenantId: '1', tenantCode: 'one', tenantType: 'PLATFORM', tenantName: '租户一', tenantVersion: '0' },
            { tenantId: '2', tenantCode: 'two', tenantType: 'ORGANIZATION', tenantName: '租户二', tenantVersion: '0' }
          ], selectionTokenExpiresAt: '2026-07-09T10:00:00Z' }
      })
    }));

    const result = await loginAdmin({ account: 'admin', password: 'secret' });

    expect(result).toEqual(expect.objectContaining({
      status: 'TENANT_SELECTION_REQUIRED',
      selectionToken: 'selection-token'
    }));
  });

  it('completes selection, lists memberships, and switches tenant through dedicated endpoints', async () => {
    const authenticated = { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'token-2', accessTokenExpiresAt: '2026-07-09T10:00:00Z', refreshToken: 'refresh-token-2', refreshTokenExpiresAt: '2026-08-09T10:00:00Z', sessionId: '9002' };
    const tenant = { tenantId: '2', tenantCode: 'two', tenantType: 'ORGANIZATION', tenantName: '租户二', tenantVersion: '0' };
    const fetchMock = vi.fn()
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: authenticated }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: [tenant] }) })
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: authenticated }) });
    vi.stubGlobal('fetch', fetchMock);

    await completeTenantSelection('selection-token', '2');
    await fetchAvailableTenants();
    await switchTenant('2');

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/auth/tenant-selection',
      '/api/v1/auth/tenants',
      '/api/v1/auth/tenant'
    ]);
    expect(fetchMock.mock.calls[0][1].body).toBe(JSON.stringify({
      selectionToken: 'selection-token',
      tenantId: '2',
      clientCode: 'platform-admin-web'
    }));
    expect(fetchMock.mock.calls[2][1]).toEqual(expect.objectContaining({
      method: 'PUT',
      body: JSON.stringify({ tenantId: '2' })
    }));
  });

  it('fetches the current identity from the auth endpoint', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: { app: { appId: "10", appCode: 'platform', appName: 'Platform Console', appVersion: "0" }, dataScopes: [], tenant: { tenantId: '1', tenantCode: 'platform-default', tenantType: 'PLATFORM', tenantName: '默认平台租户', tenantVersion: "1" }, principal: { principalType: 'SYS_USER' as const, principalId: '1001', displayName: 'Admin', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }
      })
    });
    vi.stubGlobal('fetch', fetchMock);

    const result = await fetchAuthMe();

    expect(fetchMock).toHaveBeenCalledWith('/api/v1/auth/me', expect.any(Object));
    expect(result.app).toEqual({ appId: '10', appCode: 'platform', appName: 'Platform Console', appVersion: "0" });
  });

  it('normalizes backend app context from the auth endpoint', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: { tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: '管理租户', tenantVersion: "1" }, app: { appId: "10", appCode: 'platform', appName: 'Platform Console', appVersion: "0" }, principal: { principalType: 'SYS_USER' as const, principalId: '1001', displayName: 'Operator', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], orgIds: [], positionIds: [], dataScopes: [], primaryOrgId: null, traceId: null, authMethod: 'BEARER' as const }
      })
    }));

    await expect(fetchAuthMe()).resolves.toEqual(expect.objectContaining({
      app: { appId: '10', appCode: 'platform', appName: 'Platform Console', appVersion: "0" }
    }));
  });

  it('normalizes backend principal user type for external users', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: { tenant: { tenantId: '1', tenantCode: 'platform', tenantType: 'PLATFORM', tenantName: '平台租户', tenantVersion: '0' }, principal: {
            principalType: 'SYS_USER' as const,
            principalId: '7001',
            displayName: '外部账号',
            userType: 'EXTERNAL'
          }, roleCodes: [], permissionCodes: ['async-task:job:read'], orgIds: [], positionIds: [], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, dataScopes: [], primaryOrgId: null, traceId: null, authMethod: 'BEARER' as const }
      })
    }));

    await expect(fetchAuthMe()).resolves.toEqual(expect.objectContaining({
      principal: expect.objectContaining({
        principalId: '7001',
        displayName: '外部账号',
        userType: 'EXTERNAL'
      })
    }));
  });

  it('changes the current admin password through the auth endpoint', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        success: true,
        data: null
      })
    });
    vi.stubGlobal('fetch', fetchMock);

    await changeOwnPassword({
      currentPassword: 'OldSecret123!',
      newPassword: 'NewSecret123!'
    });

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/auth/password',
      expect.objectContaining({
        method: 'PUT',
        body: JSON.stringify({
          currentPassword: 'OldSecret123!',
          newPassword: 'NewSecret123!'
        })
      })
    );
  });

  it('does not refresh and retry when the current password is rejected', async () => {
    const fetchMock = vi.fn((url: string) => {
      if (url.endsWith('/auth/refresh')) {
        return Promise.resolve({
          ok: true,
          json: async () => ({
            success: true,
            data: { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'fresh-token', accessTokenExpiresAt: '2026-09-09T12:00:00Z', refreshToken: 'fresh-refresh-token', refreshTokenExpiresAt: '2026-10-09T12:00:00Z', sessionId: '9001' }
          })
        });
      }

      return Promise.resolve({
        ok: false,
        status: 401,
        json: async () => ({
          success: false,
          code: 'IAM_INVALID_CURRENT_PASSWORD',
          message: 'invalid current password'
        })
      });
    });
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-08-09T12:00:00Z', refreshToken: 'refresh-token', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(changeOwnPassword({
      currentPassword: 'WrongSecret123!',
      newPassword: 'NewSecret123!'
    })).rejects.toEqual(expect.objectContaining<Partial<ApiError>>({
      kind: 'auth',
      status: 401,
      code: 'IAM_INVALID_CURRENT_PASSWORD',
      message: 'invalid current password'
    }));

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual(['/api/v1/auth/password']);
  });
});

it('exchanges an external one-time code without inheriting an existing bearer or tenant scope', async () => {
  const { exchangeExternalLogin } = await import('./authApi');
  const fetchMock = vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data: { status: 'TENANT_SELECTION_REQUIRED', selectionToken: 'selection', selectionTokenExpiresAt: '2099-01-01', tenants: [] } }) });
  vi.stubGlobal('fetch', fetchMock);
  await exchangeExternalLogin('dingtalk', 'C'.repeat(43), 'V'.repeat(43), 'platform-admin-web');
  expect(fetchMock).toHaveBeenCalledOnce();
  const init = fetchMock.mock.calls[0][1] as RequestInit;
  expect(new Headers(init.headers).get('Authorization')).toBeNull();
  expect(JSON.parse(init.body as string)).toEqual({ clientCode: 'platform-admin-web', code: 'C'.repeat(43), verifier: 'V'.repeat(43) });
});
