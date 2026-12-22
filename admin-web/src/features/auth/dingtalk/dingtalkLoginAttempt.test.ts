import { webcrypto } from 'node:crypto';
import { afterEach, expect, it, vi } from 'vitest';
import { startDingtalkLogin } from '../../../shared/api/authApi';
import { beginDingtalkLogin, clearDingtalkAttempt, currentDingtalkAttempt } from './dingtalkLoginAttempt';
vi.mock('../../../shared/api/authApi', () => ({ authClientCode: 'platform-admin-web', startDingtalkLogin: vi.fn() }));
afterEach(() => { clearDingtalkAttempt(); vi.unstubAllGlobals(); });
it('saves only a random verifier and local attempt metadata and hashes its challenge', async () => {
  vi.stubGlobal('crypto', webcrypto);
  vi.mocked(startDingtalkLogin).mockResolvedValue({ scanUri: 'https://sso.example.test/scan', expiresAt: '2026-10-14' });
  expect(await beginDingtalkLogin()).toBe('https://sso.example.test/scan');
  const attempt = currentDingtalkAttempt()!;
  expect(attempt.verifier).toMatch(/^[A-Za-z0-9_-]{43}$/);
  const digest = await webcrypto.subtle.digest('SHA-256', new TextEncoder().encode(attempt.verifier));
  expect(startDingtalkLogin).toHaveBeenCalledWith(Buffer.from(digest).toString('hex'));
  expect(Object.keys(attempt).sort()).toEqual(['clientCode', 'expiresAt', 'id', 'sessionRevision', 'verifier']);
  expect(JSON.stringify(attempt)).not.toContain('access_token');
});
it('rejects an off-site pending scan after authentication changes and returns to signed out', async () => {
  const { clearAuthSession, setAuthSession, getAuthSessionRevision } = await import('../../../shared/api/authSessionStorage');
  const { saveDingtalkAttempt } = await import('./dingtalkLoginAttempt');
  clearAuthSession();
  saveDingtalkAttempt({ id: 'off-site', verifier: 'V'.repeat(43), clientCode: 'platform-admin-web', sessionRevision: getAuthSessionRevision(), expiresAt: Date.now() + 60000 });
  setAuthSession({ accessToken: 'synthetic-other-tab', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'synthetic-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  clearAuthSession();
  expect(currentDingtalkAttempt()).toBeNull();
});
it('keeps the pending browser generation stable during token refresh', async () => {
  const { setAuthSession, refreshAuthSessionToken, getAuthSessionRevision, clearAuthSession } = await import('../../../shared/api/authSessionStorage');
  const { saveDingtalkAttempt } = await import('./dingtalkLoginAttempt');
  const session = { accessToken: 'controlled-access', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'controlled-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' };
  setAuthSession(session);
  saveDingtalkAttempt({ id: 'refresh-stable', verifier: 'V'.repeat(43), clientCode: 'platform-admin-web', sessionRevision: getAuthSessionRevision(), expiresAt: Date.now() + 60000 });
  refreshAuthSessionToken({ ...session, accessToken: 'rotated-access' });
  expect(currentDingtalkAttempt()?.id).toBe('refresh-stable'); clearAuthSession();
});

it('binds a validated return path to the pending login attempt', async () => {
  vi.stubGlobal('crypto', webcrypto);
  vi.mocked(startDingtalkLogin).mockResolvedValue({ scanUri: 'https://sso.example.test/scan', expiresAt: '2026-10-14' });
  await beginDingtalkLogin('/platform/async-jobs?status=FAILED#jobs');
  expect(currentDingtalkAttempt()?.returnPath).toBe('/platform/async-jobs?status=FAILED#jobs');

  await beginDingtalkLogin('//other.example/platform/async-jobs');
  expect(currentDingtalkAttempt()?.returnPath).toBeUndefined();
});
