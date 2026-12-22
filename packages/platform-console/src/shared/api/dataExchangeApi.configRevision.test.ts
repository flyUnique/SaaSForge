import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import { captureDataSourceConfigRevision } from './dataExchangeApi';

describe('captureDataSourceConfigRevision', () => {
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('captures on the target with string IDs and no credential payload', async () => {
    const fetcher = vi.fn().mockResolvedValue(new Response(JSON.stringify({
      success: true, data: { revisionId: '9007199254740993' }
    }), { status: 200 }));
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(captureDataSourceConfigRevision('9007199254740992'))
      .resolves.toEqual({ revisionId: '9007199254740993' });
    expect(fetcher).toHaveBeenCalledWith(
      '/api/v1/data-exchange/data-source-versions/9007199254740992/configuration-revisions',
      expect.objectContaining({ method: 'POST', body: undefined })
    );
  });

  it('rejects a numeric revision ID from the server', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({
      success: true, data: { revisionId: 9007199254740992 }
    }), { status: 200 })));
    setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(captureDataSourceConfigRevision('3102')).rejects.toThrow('Invalid configuration revision');
  });
});
