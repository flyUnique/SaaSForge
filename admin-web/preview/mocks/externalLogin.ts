import type { TenantSelectionLoginResponse } from '../../src/shared/api/authTypes';
import { clearExternalLoginAttempt, currentExternalLoginAttempt } from '../../src/features/auth/externalLoginAttempt';
import { checksum, MockFailure, type DemoRequest } from './runtime';
import { demoTenants } from './tenants';

export const scanRoute = '/preview/dingtalk';
let pending: { challenge: string; expiresAt: number; code?: string } | undefined;

export function tenantSelection(): TenantSelectionLoginResponse {
  return {
    status: 'TENANT_SELECTION_REQUIRED',
    selectionToken: crypto.randomUUID(),
    selectionTokenExpiresAt: new Date(Date.now() + 300000).toISOString(),
    tenants: demoTenants
  };
}

export function cancelScan() {
  const returnPath = currentExternalLoginAttempt()?.returnPath;
  clearExternalLoginAttempt();
  pending = undefined;
  return returnPath;
}

export function canConfirmScan() {
  return (
    !!pending &&
    !pending.code &&
    Date.now() < pending.expiresAt &&
    currentExternalLoginAttempt()?.providerCode === 'dingtalk'
  );
}

export function confirmScan() {
  if (!pending || !canConfirmScan()) return;
  pending.code = btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32))))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return '/login/external/dingtalk/callback?code=' + pending.code;
}

// The identity provider is simulated on a hash route. The login button, callback
// loader, exchange contract and tenant picker run through the regular client.
export async function externalLogin({ path, method, body }: DemoRequest) {
  if (path === '/auth/bootstrap' && method === 'GET')
    return { externalLoginProviders: [{ code: 'dingtalk', displayName: '钉钉登录' }] };
  if (path === '/auth/external/dingtalk/start' && method === 'POST') {
    const url = new URL(location.pathname, location.origin);
    url.hash = scanRoute;
    pending = { challenge: String(body.challengeDigest), expiresAt: Date.now() + 300000 };
    return { authorizationUri: url.href, expiresAt: new Date(pending.expiresAt).toISOString() };
  }
  if (path === '/auth/external/dingtalk/exchange' && method === 'POST') {
    const attempt = pending;
    pending = undefined;
    if (
      !attempt?.code ||
      attempt.code !== body.code ||
      Date.now() >= attempt.expiresAt ||
      attempt.challenge !== (await checksum(new TextEncoder().encode(String(body.verifier)).buffer))
    )
      throw new MockFailure('本次登录已失效，请重新发起', 400);
    return tenantSelection();
  }
  throw new MockFailure('未配置该登录方式', 404);
}
