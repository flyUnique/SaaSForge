import { afterEach, expect, it, vi } from 'vitest';
import { getCredential, listCredentialConnections, listCredentials } from './credentialApi';
import * as http from './httpClient';

afterEach(() => { vi.restoreAllMocks(); });

it('scopes credential option requests to their selected resource and forwards cancellation without caching', async () => {
  const { signal } = new AbortController();
  const init = { signal, cache: 'no-store' };
  const send = vi.spyOn(http, 'requestJson').mockRejectedValue(new Error('offline'));
  await expect(listCredentials({ pageNo: 1, pageSize: 20 }, 'app', signal)).rejects.toThrow('offline');
  expect(send).toHaveBeenLastCalledWith(expect.stringMatching(/^\/app-credentials\?/), init);
  await expect(getCredential('42', 'tenant', signal)).rejects.toThrow('offline');
  expect(send).toHaveBeenLastCalledWith('/credentials/42', init);
  await expect(listCredentialConnections('42', signal)).rejects.toThrow('offline');
  expect(send).toHaveBeenLastCalledWith('/credentials/42/oauth-connections', init);
});

it('rejects details or connections for other credentials even when the response shape is valid', async () => {
  const send = vi.spyOn(http, 'requestJson').mockResolvedValueOnce({
    id: '9007199254740993', code: 'shared', name: '共享凭据', kind: 'API_KEY', status: 'ACTIVE',
    currentVersion: '7', policyGeneration: '2', versionNo: '4', expiresAt: null,
    createdAt: '2026-11-06T00:00:00Z', updatedAt: '2026-11-06T00:00:00Z'
  });
  await expect(getCredential('9007199254740992')).rejects.toThrow('凭据详情与当前选择不一致');
  const connection = { id: '501', credentialId: '42', code: 'primary', status: 'READY', generation: '3',
    versionNo: '2', consentScopes: [], consentAudiences: [], primaryAudience: null };
  send.mockResolvedValueOnce([connection, { ...connection, id: '502', credentialId: '43' }]);
  await expect(listCredentialConnections('42')).rejects.toThrow('授权连接与当前凭据不一致');
  send.mockResolvedValueOnce([connection]);
  expect(await listCredentialConnections('42')).toMatchObject([{ id: '501', credentialId: '42' }]);
});
