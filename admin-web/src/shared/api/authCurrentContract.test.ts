import { afterEach, expect, it, vi } from 'vitest';
import { fetchAuthMe, loginAdmin } from './authApi';
import { clearAuthSession } from './authSessionStorage';
const me = { tenant: { tenantId: '1', tenantCode: 'admin', tenantType: 'ADMIN', tenantName: 'Admin', tenantVersion: '0' }, app: { appId: '2', appCode: 'platform', appName: 'Platform', appVersion: '0' }, principal: { principalType: 'SYS_USER', principalId: '3', displayName: 'Admin', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' };
const mock = (data: unknown) => vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data }) }));
afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
it('returns only the current tenant/app/principal DTO', async () => { mock(me); await expect(fetchAuthMe()).resolves.toEqual(me); });
it('rejects the previous user/tenantContext DTO', async () => { mock({ user: { userId: '3' }, tenantContext: me.tenant, app: me.app, permissions: [], roles: [] }); await expect(fetchAuthMe()).rejects.toThrow(); });
it.each([10, undefined, '0', '9223372036854775808'])('rejects invalid App ID %s', async appId => { mock({ ...me, app: { ...me.app, appId } }); await expect(fetchAuthMe()).rejects.toThrow(); });
it.each(['sessionId', 'accessTokenExpiresAt', 'refreshTokenExpiresAt'] as const)('requires complete issued session %s', async field => { mock({ status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'token', refreshToken: 'refresh', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '3', [field]: undefined }); await expect(loginAdmin({ account: 'admin', password: 'secret' })).rejects.toThrow(); });
it.each(['sessionId', 'refreshTokenExpiresAt', 'status', 'tokenType'] as const)('rejects incomplete refresh response %s instead of reusing the prior session', async field => {
  const { replaceAuthSession, getAuthSession } = await import('./authSessionStorage');
  const { requestJson } = await import('./httpClient');
  replaceAuthSession({ accessToken: 'old', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'old-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '3' });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => ({
    ok: url.endsWith('/auth/refresh'), status: url.endsWith('/auth/refresh') ? 200 : 401,
    json: async () => url.endsWith('/auth/refresh') ? { success: true, data: { status: 'AUTHENTICATED', tokenType: 'Bearer', accessToken: 'next', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'next-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '3', [field]: undefined } } : { success: false, code: 'UNAUTHORIZED' }
  })));
  await expect(requestJson('/iam/roles')).rejects.toMatchObject({ code: 'AUTH_REFRESH_FAILED' });
  expect(getAuthSession()).toBeNull();
});
