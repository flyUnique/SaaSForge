import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { answerExternalAuthChallenge, createExternalSiteAccount, getExternalAuthChallenge, getExternalSiteAccount, listExternalSiteAccounts, updateExternalSiteAccount } from './externalAutomationApi';

describe('external site account owner contract', () => {
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('queries by explicit owner and configured site', async () => {
    const fetch = respondWith({ items: [accountResponse()], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false });
    const query = { pageNo: 1, pageSize: 20, ownerType: 'SYS_USER', ownerId: '1001', siteCode: 'configured-site' };

    const result = await listExternalSiteAccounts(query);

    const url = new URL(fetch.mock.calls[0][0] as string, 'https://example.test');
    expect(url.searchParams.get('ownerType')).toBe('SYS_USER');
    expect(url.searchParams.get('ownerId')).toBe('1001');
    expect(url.searchParams.get('siteCode')).toBe('configured-site');
    expect(result.items[0]).toMatchObject({ ownerType: 'SYS_USER', ownerId: '1001' });
  });

  it('rejects an unrelated account when resolving a credential binding link', async () => {
    respondWith(accountResponse());
    await expect(getExternalSiteAccount('9007199254740993')).rejects.toThrow('Invalid external site account');
  });

  it('submits the explicit owner and credentials', async () => {
    const fetch = respondWith(accountResponse());
    const payload = {
      ownerType: 'SYS_USER', ownerId: '1001', siteCode: 'configured-site', accountAlias: 'Sample account',
      loginId: 'sample-user', authMode: 'PASSWORD' as const, credentialId:'41',
      siteProfile: { region: 'test' }
    };

    await createExternalSiteAccount(payload);

    const body = JSON.parse((fetch.mock.calls[0][1] as RequestInit).body as string);
    expect(body).toMatchObject({ ownerType: 'SYS_USER', ownerId: '1001', siteCode: 'configured-site', credentialId:payload.credentialId, siteProfile: payload.siteProfile });
  });

  it('updates account presentation', async () => {
    const fetch = respondWith(accountResponse());
    const payload = { accountAlias: 'Renamed account', siteProfile: { region: 'test' } };

    await updateExternalSiteAccount('100', payload);

    expect(JSON.parse((fetch.mock.calls[0][1] as RequestInit).body as string)).toEqual({
      accountAlias: 'Renamed account', siteProfile: { region: 'test' }
    });
  });
  it('keeps challenge identifiers as strings and explicitly confirms the answer', async () => {
    const challenge = { challengeId: '9007199254740995', externalSiteAccountId: '100', jobId: '9007199254740993', type: 'SMS', status: 'PENDING', expiresAt: '2099-01-01T00:00:00Z', attemptCount: 0 };
    const fetch = respondWith(challenge);
    expect(await getExternalAuthChallenge(challenge.challengeId)).toEqual(challenge);
    await answerExternalAuthChallenge(challenge.challengeId, '123456');
    expect(JSON.parse((fetch.mock.calls[1][1] as RequestInit).body as string)).toEqual({ code: '123456', confirmed: true });
  });
  it('rejects numeric challenge identifiers and empty codes', async () => {
    respondWith({ challengeId: 9007199254740992, externalSiteAccountId: '100', jobId: '200', type: 'SMS', status: 'PENDING', expiresAt: '2099-01-01T00:00:00Z', attemptCount: 0 });
    await expect(getExternalAuthChallenge('200')).rejects.toThrow();
    await expect(answerExternalAuthChallenge('200', ' ')).rejects.toThrow('请输入验证码');
  });
});

function respondWith(data: unknown) {
  setAuthSession({ accessToken: 'test-access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  const fetch = vi.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data }) });
  vi.stubGlobal('fetch', fetch);
  return fetch;
}

function accountResponse() {
  return {
    accountId: '100', ownerType: 'SYS_USER', ownerId: '1001', siteCode: 'configured-site',
    accountAlias: 'Sample account', accountDisplayMask: 'sam***', authMode: 'PASSWORD', siteProfile: {},
    status: 'ACTIVE', credentialId:'41',credentialBindingId:'51',accountBindingGeneration:'1',currentCredentialIdentity:{credentialId:'41',materialVersion:'1',accountBindingGeneration:'1'},verifiedCredentialIdentity:{credentialId:'41',materialVersion:'1',accountBindingGeneration:'1'},currentIdentityVerified:true,versionNo:'2',
    createdAt: '2026-09-30T10:00:00Z', updatedAt: '2026-09-30T10:00:00Z'
  };
}
