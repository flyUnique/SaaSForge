import { authClientCode, startDingtalkLogin } from '../../../shared/api/authApi';
import { getAuthSessionRevision } from '../../../shared/api/authSessionStorage';
import { safeInternalPath } from '../navigationReturnPath';

export type DingtalkAttempt = {
  id: string;
  verifier: string;
  clientCode: string;
  sessionRevision: string;
  expiresAt: number;
  returnPath?: string;
};
const key = 'saasforge.dingtalk.login-attempt';
export function saveDingtalkAttempt(attempt: DingtalkAttempt) { sessionStorage.setItem(key, JSON.stringify(attempt)); }
export function clearDingtalkAttempt() { sessionStorage.removeItem(key); }
export function currentDingtalkAttempt(): DingtalkAttempt | null {
  try {
    const raw: unknown = JSON.parse(sessionStorage.getItem(key) ?? 'null');
    if (!raw || typeof raw !== 'object') return null;
    const value = raw as Partial<DingtalkAttempt>;
    const sessionRevision = getAuthSessionRevision();
    if (typeof value.id !== 'string' || !value.id || typeof value.verifier !== 'string' || !/^[A-Za-z0-9_-]{43}$/.test(value.verifier)
      || typeof value.clientCode !== 'string' || value.clientCode !== authClientCode || value.sessionRevision !== sessionRevision
      || typeof value.expiresAt !== 'number' || !Number.isFinite(value.expiresAt) || value.expiresAt <= Date.now()) return null;
    const returnPath = safeInternalPath(value.returnPath);
    return {
      id: value.id,
      verifier: value.verifier,
      clientCode: value.clientCode,
      sessionRevision,
      expiresAt: value.expiresAt,
      ...(returnPath && { returnPath })
    };
  } catch { return null; }
}
export function requireCurrentDingtalkAttempt(expected: DingtalkAttempt) {
  const current = currentDingtalkAttempt();
  if (!current || current.id !== expected.id || current.verifier !== expected.verifier || current.returnPath !== expected.returnPath) throw new Error('扫码登录已失效，请重新发起登录');
}
export async function beginDingtalkLogin(destination?: string): Promise<string> {
  clearDingtalkAttempt();
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  const verifier = btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  const returnPath = safeInternalPath(destination);
  const attempt: DingtalkAttempt = { id: crypto.randomUUID(), verifier, clientCode: authClientCode, sessionRevision: getAuthSessionRevision(), expiresAt: Date.now() + 10 * 60 * 1000, returnPath };
  saveDingtalkAttempt(attempt);
  try {
    const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
    const challengeDigest = Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('');
    requireCurrentDingtalkAttempt(attempt);
    const result = await startDingtalkLogin(challengeDigest); requireCurrentDingtalkAttempt(attempt);
    // The server owns this URI. Reject non-web schemes before opening the registered scan page.
    const uri = new URL(result.scanUri);
    if (uri.protocol !== 'https:' && !(uri.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(uri.hostname))) throw new Error('扫码入口无效');
    return uri.href;
  } catch (error) { if (currentDingtalkAttempt()?.id === attempt.id) clearDingtalkAttempt(); throw error; }
}
