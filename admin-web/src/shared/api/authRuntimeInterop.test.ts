import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  clearAuthSession as clearAdminAuthSession,
  getAuthSession as getAdminAuthSession,
  setAuthSession as setAdminAuthSession,
  refreshAuthSessionToken as refreshAdminAuthSessionToken
} from './authSessionStorage';
import { requestJson as requestAdminJson } from './httpClient';
import {
  clearAuthSession as clearPlatformAuthSession,
  getAuthSession as getPlatformAuthSession,
  refreshAuthSessionToken as refreshPlatformAuthSessionToken,
  setAuthSession as setPlatformAuthSession
} from '../../../../packages/platform-console/src/shared/api/authSessionStorage';
import { requestJson as requestPlatformJson } from '../../../../packages/platform-console/src/shared/api/httpClient';

describe('auth runtime interop', () => {
  afterEach(() => {
    clearPlatformAuthSession();
    clearAdminAuthSession();
    window.localStorage.clear();
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  it('uses the host-refreshed session before a platform request tries to rotate the old refresh token', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-07-09T10:01:00Z'));
    const stalePlatformSession = setPlatformAuthSession({ accessToken: 'expired-access-token', accessTokenExpiresAt: '2026-07-09T10:00:00Z', refreshToken: 'refresh-token-a', refreshTokenExpiresAt: '2026-08-09T10:00:00Z', sessionId: '9001' });

    expect(getPlatformAuthSession()).toEqual(stalePlatformSession);

    refreshAdminAuthSessionToken({ accessToken: 'fresh-access-token', accessTokenExpiresAt: '2026-07-09T12:00:00Z', refreshToken: 'refresh-token-b', refreshTokenExpiresAt: '2026-08-09T12:00:00Z', sessionId: '9001' });

    const fetchMock = vi.fn((url: string) => {
      if (url.endsWith('/auth/refresh')) {
        return Promise.resolve({
          ok: false,
          status: 401,
          json: async () => ({
            success: false,
            code: 'AUTH_REFRESH_REUSED',
            message: 'refresh token reused'
          })
        });
      }
      return Promise.resolve({
        ok: true,
        json: async () => ({
          success: true,
          data: ['ok']
        })
      });
    });
    vi.stubGlobal('fetch', fetchMock);

    await expect(requestPlatformJson('/iam/roles')).resolves.toEqual(['ok']);

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/iam/roles',
      expect.objectContaining({
        headers: expect.objectContaining({
          Authorization: 'Bearer fresh-access-token'
        })
      })
    );
  });

  it('uses the platform-refreshed session before an admin request tries to rotate the old refresh token', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-07-09T10:01:00Z'));
    const staleAdminSession = setAdminAuthSession({ accessToken: 'expired-access-token', accessTokenExpiresAt: '2026-07-09T10:00:00Z', refreshToken: 'refresh-token-a', refreshTokenExpiresAt: '2026-08-09T10:00:00Z', sessionId: '9001' });

    expect(getAdminAuthSession()).toEqual(staleAdminSession);

    refreshPlatformAuthSessionToken({ accessToken: 'fresh-access-token', accessTokenExpiresAt: '2026-07-09T12:00:00Z', refreshToken: 'refresh-token-b', refreshTokenExpiresAt: '2026-08-09T12:00:00Z', sessionId: '9001' });

    const fetchMock = vi.fn((url: string) => {
      if (url.endsWith('/auth/refresh')) {
        return Promise.resolve({
          ok: false,
          status: 401,
          json: async () => ({
            success: false,
            code: 'AUTH_REFRESH_REUSED',
            message: 'refresh token reused'
          })
        });
      }
      return Promise.resolve({
        ok: true,
        json: async () => ({
          success: true,
          data: ['ok']
        })
      });
    });
    vi.stubGlobal('fetch', fetchMock);

    await expect(requestAdminJson('/iam/roles')).resolves.toEqual(['ok']);

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/iam/roles',
      expect.objectContaining({
        headers: expect.objectContaining({
          Authorization: 'Bearer fresh-access-token'
        })
      })
    );
  });
});
