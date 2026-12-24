import { authClientCode, startExternalLogin } from '../../shared/api/authApi';
import { getAuthSessionRevision, getAuthTabStorage } from '../../shared/api/authSessionStorage';
import { safeInternalPath } from './navigationReturnPath';

export type ExternalLoginAttempt = {
  id: string;
  providerCode: string;
  loginEntryCode?: string;
  verifier: string;
  clientCode: string;
  sessionRevision: string;
  expiresAt: number;
  returnPath?: string;
};

const key = 'saasforge.external.login-attempt';

export function saveExternalLoginAttempt(attempt: ExternalLoginAttempt) {
  getAuthTabStorage().setItem(key, JSON.stringify(attempt));
}

export function clearExternalLoginAttempt() {
  getAuthTabStorage().removeItem(key);
}

export function currentExternalLoginAttempt(): ExternalLoginAttempt | null {
  try {
    const raw: unknown = JSON.parse(getAuthTabStorage().getItem(key) ?? 'null');
    if (!raw || typeof raw !== 'object') return null;
    const value = raw as Partial<ExternalLoginAttempt>;
    const sessionRevision = getAuthSessionRevision();
    if (typeof value.id !== 'string' || !value.id || typeof value.providerCode !== 'string' || !/^[a-z0-9][a-z0-9_-]{0,63}$/.test(value.providerCode)
      || typeof value.verifier !== 'string' || !/^[A-Za-z0-9_-]{43}$/.test(value.verifier)
      || typeof value.clientCode !== 'string' || value.clientCode !== authClientCode || value.sessionRevision !== sessionRevision
      || typeof value.expiresAt !== 'number' || !Number.isFinite(value.expiresAt) || value.expiresAt <= Date.now()) return null;
    const returnPath = safeInternalPath(value.returnPath);
    const loginEntryCode = typeof value.loginEntryCode === 'string' && value.loginEntryCode.trim() ? value.loginEntryCode : undefined;
    return { id: value.id, providerCode: value.providerCode, ...(loginEntryCode && { loginEntryCode }), verifier: value.verifier, clientCode: value.clientCode,
      sessionRevision, expiresAt: value.expiresAt, ...(returnPath && { returnPath }) };
  } catch { return null; }
}

export function requireCurrentExternalLoginAttempt(expected: ExternalLoginAttempt) {
  const current = currentExternalLoginAttempt();
  if (!current || current.id !== expected.id || current.providerCode !== expected.providerCode
    || current.loginEntryCode !== expected.loginEntryCode
    || current.verifier !== expected.verifier || current.returnPath !== expected.returnPath) {
    throw new Error('外部登录已失效，请重新发起登录');
  }
}

export async function beginExternalLogin(providerCode: string, destination?: string, loginEntryCode?: string): Promise<string> {
  if (!/^[a-z0-9][a-z0-9_-]{0,63}$/.test(providerCode)) throw new Error('登录方式无效');
  clearExternalLoginAttempt();
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  const verifier = btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  const returnPath = safeInternalPath(destination);
  const attempt: ExternalLoginAttempt = { id: crypto.randomUUID(), providerCode, ...(loginEntryCode && { loginEntryCode }), verifier, clientCode: authClientCode,
    sessionRevision: getAuthSessionRevision(), expiresAt: Date.now() + 10 * 60 * 1000, returnPath };
  saveExternalLoginAttempt(attempt);
  try {
    const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
    const challengeDigest = Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('');
    requireCurrentExternalLoginAttempt(attempt);
    const result = loginEntryCode
      ? await startExternalLogin(providerCode, challengeDigest, loginEntryCode)
      : await startExternalLogin(providerCode, challengeDigest);
    requireCurrentExternalLoginAttempt(attempt);
    const uri = new URL(result.authorizationUri);
    if (uri.protocol !== 'https:' && !(uri.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(uri.hostname))) throw new Error('登录入口无效');
    return uri.href;
  } catch (error) {
    if (currentExternalLoginAttempt()?.id === attempt.id) clearExternalLoginAttempt();
    throw error;
  }
}
