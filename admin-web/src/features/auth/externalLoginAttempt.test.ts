import { webcrypto } from 'node:crypto';
import { afterEach, expect, it, vi } from 'vitest';
import { startExternalLogin } from '../../shared/api/authApi';
import { beginExternalLogin, clearExternalLoginAttempt, currentExternalLoginAttempt } from './externalLoginAttempt';
vi.mock('../../shared/api/authApi', () => ({ authClientCode: 'platform-admin-web', startExternalLogin: vi.fn() }));
afterEach(() => { clearExternalLoginAttempt(); vi.unstubAllGlobals(); });
it('saves only a random verifier and local attempt metadata and hashes its challenge', async () => {
  vi.stubGlobal('crypto', webcrypto);
  vi.mocked(startExternalLogin).mockResolvedValue({ authorizationUri: 'https://sso.example.test/scan', expiresAt: '2026-10-14' });
  expect(await beginExternalLogin('dingtalk')).toBe('https://sso.example.test/scan');
  const attempt = currentExternalLoginAttempt()!;
  expect(attempt.verifier).toMatch(/^[A-Za-z0-9_-]{43}$/);
  const digest = await webcrypto.subtle.digest('SHA-256', new TextEncoder().encode(attempt.verifier));
  expect(startExternalLogin).toHaveBeenCalledWith('dingtalk', Buffer.from(digest).toString('hex'));
  expect(Object.keys(attempt).sort()).toEqual(['clientCode', 'expiresAt', 'id', 'providerCode', 'sessionRevision', 'verifier']);
  expect(JSON.stringify(attempt)).not.toContain('access_token');
});
it('rejects an off-site pending scan after authentication changes and returns to signed out', async () => {
  const { clearAuthSession, setAuthSession, getAuthSessionRevision } = await import('../../shared/api/authSessionStorage');
  const { saveExternalLoginAttempt } = await import('./externalLoginAttempt');
  clearAuthSession();
  saveExternalLoginAttempt({ providerCode: 'dingtalk', id: 'off-site', verifier: 'V'.repeat(43), clientCode: 'platform-admin-web', sessionRevision: getAuthSessionRevision(), expiresAt: Date.now() + 60000 });
  setAuthSession({ accessToken: 'synthetic-other-tab', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'synthetic-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  clearAuthSession();
  expect(currentExternalLoginAttempt()).toBeNull();
});
it('keeps the pending browser generation stable during token refresh', async () => {
  const { setAuthSession, refreshAuthSessionToken, getAuthSessionRevision, clearAuthSession } = await import('../../shared/api/authSessionStorage');
  const { saveExternalLoginAttempt } = await import('./externalLoginAttempt');
  const session = { accessToken: 'controlled-access', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'controlled-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' };
  setAuthSession(session);
  saveExternalLoginAttempt({ providerCode: 'dingtalk', id: 'refresh-stable', verifier: 'V'.repeat(43), clientCode: 'platform-admin-web', sessionRevision: getAuthSessionRevision(), expiresAt: Date.now() + 60000 });
  refreshAuthSessionToken({ ...session, accessToken: 'rotated-access' });
  expect(currentExternalLoginAttempt()?.id).toBe('refresh-stable'); clearAuthSession();
});

it('binds a validated return path to the pending login attempt', async () => {
  vi.stubGlobal('crypto', webcrypto);
  vi.mocked(startExternalLogin).mockResolvedValue({ authorizationUri: 'https://sso.example.test/scan', expiresAt: '2026-10-14' });
  await beginExternalLogin('dingtalk', '/platform/async-jobs?status=FAILED#jobs');
  expect(currentExternalLoginAttempt()?.returnPath).toBe('/platform/async-jobs?status=FAILED#jobs');

  await beginExternalLogin('dingtalk', '//other.example/platform/async-jobs');
  expect(currentExternalLoginAttempt()?.returnPath).toBeUndefined();
});

it('passes the server-owned tenant login entry through the start request', async () => {
  vi.stubGlobal('crypto', webcrypto);
  vi.mocked(startExternalLogin).mockResolvedValue({ authorizationUri: 'https://sso.example.test/scan', expiresAt: '2026-10-14' });
  await beginExternalLogin('wecom', undefined, 'tenant-a-wecom');
  expect(startExternalLogin).toHaveBeenCalledWith('wecom', expect.stringMatching(/^[0-9a-f]{64}$/), 'tenant-a-wecom');
  expect(currentExternalLoginAttempt()?.loginEntryCode).toBe('tenant-a-wecom');
});

it('keeps a memory-only login attempt independent of a pending browser sign-in', async () => {
  const { configureAuthSessionStorage, getAuthSessionRevision } = await import('../../shared/api/authSessionStorage');
  const { saveExternalLoginAttempt } = await import('./externalLoginAttempt');
  const save = (id: string) => saveExternalLoginAttempt({
    id, providerCode: 'dingtalk', verifier: 'V'.repeat(43), clientCode: 'platform-admin-web',
    sessionRevision: getAuthSessionRevision(), expiresAt: Date.now() + 60000
  });
  save('browser');
  const before = { ...sessionStorage };
  try {
    configureAuthSessionStorage({ namespace: 'saasforge.prototype', storage: 'memory' });
    expect(currentExternalLoginAttempt()).toBeNull();
    save('memory');
    expect(currentExternalLoginAttempt()?.id).toBe('memory');
    expect({ ...sessionStorage }).toEqual(before);
    clearExternalLoginAttempt();
    expect(currentExternalLoginAttempt()).toBeNull();
  } finally {
    configureAuthSessionStorage({ namespace: 'saasforge.admin' });
  }
  expect(currentExternalLoginAttempt()?.id).toBe('browser');
});
