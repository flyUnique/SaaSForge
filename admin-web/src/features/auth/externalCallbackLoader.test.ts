import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { getAuthSessionRevision } from '../../shared/api/authSessionStorage';
import { exchangeExternalLogin } from '../../shared/api/authApi';
import { saveExternalLoginAttempt, clearExternalLoginAttempt } from './externalLoginAttempt';
import { loadExternalLoginCallback } from './externalCallbackLoader';
vi.mock('../../shared/api/authApi', () => ({ exchangeExternalLogin: vi.fn(), authClientCode: 'platform-admin-web' }));
const code = 'C'.repeat(43), verifier = 'V'.repeat(43);
beforeEach(() => { clearExternalLoginAttempt(); vi.clearAllMocks(); window.history.replaceState(null, '', '/login/external/dingtalk/callback'); });
afterEach(() => { clearExternalLoginAttempt(); });
it('exchanges once and adopts once across duplicate loaders and StrictMode effects', async () => {
  saveExternalLoginAttempt({ providerCode: 'dingtalk', id: 'attempt', verifier, clientCode: 'platform-admin-web', sessionRevision: getAuthSessionRevision(), expiresAt: Date.now() + 60000, returnPath: '/platform/async-jobs?status=FAILED#jobs' });
  const result = { status: 'TENANT_SELECTION_REQUIRED' as const, selectionToken: 'selection', selectionTokenExpiresAt: '2099-01-01', tenants: [] };
  vi.mocked(exchangeExternalLogin).mockResolvedValue(result);
  const url = `http://localhost/login/external/dingtalk/callback?code=${code}`;
  const [first, second] = await Promise.all([loadExternalLoginCallback('dingtalk', url), loadExternalLoginCallback('dingtalk', url)]);
  expect(first.returnPath).toBe('/platform/async-jobs?status=FAILED#jobs');
  const adopt = vi.fn().mockResolvedValue(result);
  await Promise.all([first.accept(adopt), second.accept(adopt)]);
  expect(exchangeExternalLogin).toHaveBeenCalledTimes(1); expect(adopt).toHaveBeenCalledTimes(1);
  expect(window.location.search).toBe(''); expect(sessionStorage.length).toBe(0);
});
it('refuses a late exchange after another login intent clears the attempt', async () => {
  saveExternalLoginAttempt({ providerCode: 'dingtalk', id: 'second', verifier, clientCode: 'platform-admin-web', sessionRevision: getAuthSessionRevision(), expiresAt: Date.now() + 60000 });
  let resolve!: (v: Awaited<ReturnType<typeof exchangeExternalLogin>>) => void;
  vi.mocked(exchangeExternalLogin).mockReturnValue(new Promise(r => { resolve = r; }));
  const pending = loadExternalLoginCallback('dingtalk', `http://localhost/login/external/dingtalk/callback?code=${'D'.repeat(43)}`);
  clearExternalLoginAttempt(); resolve({ status: 'TENANT_SELECTION_REQUIRED', selectionToken: 'selection', selectionTokenExpiresAt: '2099', tenants: [] });
  await expect(pending).rejects.toThrow();
});
