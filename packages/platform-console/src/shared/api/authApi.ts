import { requestJson } from './httpClient';
import { authClientCode } from '../config/runtime';
import * as w from './wire';
import type { ChangeOwnPasswordRequest, LoginRequest, LoginResult, TenantContext } from './authTypes';

import { parseAuthContext, parseIssuedSession as issuedSession, parseTenantContext } from './authContract';
export { parseAuthContext } from './authContract';
export async function loginAdmin(request: LoginRequest): Promise<LoginResult> {
  return parseLoginResult(await requestJson<unknown>('/auth/login', { method: 'POST', body: JSON.stringify({ ...request, clientCode: authClientCode }) }));
}
function parseLoginResult(value: unknown): LoginResult {
  const raw = w.object(value);
  const status = w.oneOf(['AUTHENTICATED', 'TENANT_SELECTION_REQUIRED'] as const)(raw.status);
  if (status === 'TENANT_SELECTION_REQUIRED') return { status, selectionToken: w.text(raw.selectionToken), selectionTokenExpiresAt: w.webTime(raw.selectionTokenExpiresAt), tenants: w.list(parseTenantContext)(raw.tenants) };
  return { status, session: issuedSession(raw) };
}
export async function completeTenantSelection(selectionToken: string, tenantId: string) {
  return issuedSession(await requestJson<unknown>('/auth/tenant-selection', { method: 'POST', body: JSON.stringify({ selectionToken, tenantId: w.id(tenantId), clientCode: authClientCode }) }));
}
export async function fetchAvailableTenants(): Promise<TenantContext[]> { return w.list(parseTenantContext)(await requestJson<unknown>('/auth/tenants')); }
export async function switchTenant(tenantId: string) { return issuedSession(await requestJson<unknown>('/auth/tenant', { method: 'PUT', body: JSON.stringify({ tenantId: w.id(tenantId) }) })); }
export function logoutAdmin(refreshToken?: string) { return requestJson<void>('/auth/logout', { method: 'POST', body: JSON.stringify(refreshToken ? { refreshToken, clientCode: authClientCode } : {}) }); }
export function changeOwnPassword(request: ChangeOwnPasswordRequest) { return requestJson<void>('/auth/password', { method: 'PUT', body: JSON.stringify(request) }, { retryOnUnauthorized: false }); }
export async function fetchAuthMe(bypassAuthenticatedRequestPause = false) { return parseAuthContext(await requestJson<unknown>('/auth/me', undefined, { bypassAuthenticatedRequestPause })); }

export async function fetchLoginProviders() {
  const raw = w.object(await requestJson(`/auth/bootstrap?clientCode=${encodeURIComponent(authClientCode)}`));
  return w.list(w.record({ code: w.oneOf(['dingtalk'] as const), displayName: w.text }))(raw.externalLoginProviders);
}
export async function startDingtalkLogin(challengeDigest: string) {
  if (!/^[0-9a-f]{64}$/.test(challengeDigest)) throw new w.WireContractError('challenge');
  return w.record({ scanUri: w.text, expiresAt: w.webTime })(await requestJson('/auth/dingtalk/start', { method: 'POST', body: JSON.stringify({ clientCode: authClientCode, challengeDigest }) }));
}
export async function exchangeDingtalkLogin(code: string, verifier: string, clientCode: string) {
  if (!/^[A-Za-z0-9_-]{43}$/.test(code) || !/^[A-Za-z0-9_-]{43}$/.test(verifier) || clientCode !== authClientCode) throw new w.WireContractError('exchange');
  return parseLoginResult(await requestJson('/auth/dingtalk/exchange', { method: 'POST', body: JSON.stringify({ clientCode, code, verifier }) }));
}

export { authClientCode } from '../config/runtime';
