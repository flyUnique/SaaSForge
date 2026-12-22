import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { getAuthSessionRevision } from '../../../shared/api/authSessionStorage';
import { exchangeDingtalkLogin } from '../../../shared/api/authApi';
import { saveDingtalkAttempt, clearDingtalkAttempt } from './dingtalkLoginAttempt';
import { loadDingtalkCallback } from './dingtalkCallbackLoader';
vi.mock('../../../shared/api/authApi', () => ({ exchangeDingtalkLogin: vi.fn(), authClientCode: 'platform-admin-web' }));
const code = 'C'.repeat(43), verifier = 'V'.repeat(43);
beforeEach(() => { clearDingtalkAttempt(); vi.clearAllMocks(); window.history.replaceState(null, '', '/login/dingtalk/callback'); });
afterEach(() => { clearDingtalkAttempt(); });
it('exchanges once and adopts once across duplicate loaders and StrictMode effects', async () => {
  saveDingtalkAttempt({ id: 'attempt', verifier, clientCode: 'platform-admin-web', sessionRevision: getAuthSessionRevision(), expiresAt: Date.now() + 60000, returnPath: '/platform/async-jobs?status=FAILED#jobs' });
  const result = { status: 'TENANT_SELECTION_REQUIRED' as const, selectionToken: 'selection', selectionTokenExpiresAt: '2099-01-01', tenants: [] };
  vi.mocked(exchangeDingtalkLogin).mockResolvedValue(result);
  const url = `http://localhost/login/dingtalk/callback?code=${code}`;
  const [first, second] = await Promise.all([loadDingtalkCallback(url), loadDingtalkCallback(url)]);
  expect(first.returnPath).toBe('/platform/async-jobs?status=FAILED#jobs');
  const adopt = vi.fn().mockResolvedValue(result);
  await Promise.all([first.accept(adopt), second.accept(adopt)]);
  expect(exchangeDingtalkLogin).toHaveBeenCalledTimes(1); expect(adopt).toHaveBeenCalledTimes(1);
  expect(window.location.search).toBe(''); expect(sessionStorage.length).toBe(0);
});
it('refuses a late exchange after another login intent clears the attempt', async () => {
  saveDingtalkAttempt({ id: 'second', verifier, clientCode: 'platform-admin-web', sessionRevision: getAuthSessionRevision(), expiresAt: Date.now() + 60000 });
  let resolve!: (v: Awaited<ReturnType<typeof exchangeDingtalkLogin>>) => void;
  vi.mocked(exchangeDingtalkLogin).mockReturnValue(new Promise(r => { resolve = r; }));
  const pending = loadDingtalkCallback(`http://localhost/login/dingtalk/callback?code=${'D'.repeat(43)}`);
  clearDingtalkAttempt(); resolve({ status: 'TENANT_SELECTION_REQUIRED', selectionToken: 'selection', selectionTokenExpiresAt: '2099', tenants: [] });
  await expect(pending).rejects.toThrow();
});
