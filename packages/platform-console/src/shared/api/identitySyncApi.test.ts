import { afterEach, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { bindDirectoryIdentity, pageDirectoryIdentityCandidates } from './identitySyncApi';

afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
function respond(data: unknown) {
  setAuthSession({ accessToken: 'test', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  const fetch = vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data }) });
  vi.stubGlobal('fetch', fetch); return fetch;
}
it('preserves negative external UUID and large string local IDs without scope overrides', async () => {
  const fetch = respond('9007199254740993');
  expect(await bindDirectoryIdentity('company', '-673201005', '9007199254740995')).toBe('9007199254740993');
  expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual({ sourceCode: 'company', externalUuid: '-673201005', localUserId: '9007199254740995' });
});
it('rejects numeric internal IDs at the response boundary', async () => {
  respond({ items: [{ identityId: 12, sourceCode: 'company', externalUuid: '-1', dingUserId: 'ding', status: 'ACTIVE', bindingStatus: 'UNBOUND', maintenanceMode: 'AUTHENTICATION_ONLY', userId: null, username: null, displayName: null }], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false });
  await expect(pageDirectoryIdentityCandidates('company', { pageNo: 1, pageSize: 20 })).rejects.toThrow();
});
