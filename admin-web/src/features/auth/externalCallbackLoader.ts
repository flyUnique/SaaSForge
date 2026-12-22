import type { LoaderFunctionArgs } from 'react-router-dom';
import type { LoginResult } from '../../shared/api/authTypes';
import { ApiError } from '../../shared/api/httpClient';
import { exchangeExternalLogin } from '../../shared/api/authApi';
import { clearExternalLoginAttempt, currentExternalLoginAttempt, requireCurrentExternalLoginAttempt } from './externalLoginAttempt';

export type LoadedExternalLogin = { returnPath?: string; accept: (adopt: (result: LoginResult) => Promise<LoginResult>) => Promise<LoginResult> };
let cached: { providerCode: string; code: string; promise: Promise<LoadedExternalLogin> } | undefined;

export async function loadExternalLoginCallback(providerCode: string, url: string): Promise<LoadedExternalLogin> {
  const parsed = new URL(url), code = parsed.searchParams.get('code');
  const callbackPath = `/login/external/${encodeURIComponent(providerCode)}/callback`;
  if (typeof window !== 'undefined' && window.location.pathname === callbackPath) window.history.replaceState(window.history.state, '', callbackPath);
  if (!/^[a-z0-9][a-z0-9_-]{0,63}$/.test(providerCode) || !code || !/^[A-Za-z0-9_-]{43}$/.test(code)
    || Array.from(parsed.searchParams.entries()).length !== 1) throw new Error('外部登录回调无效，请重新登录');
  if (cached?.providerCode === providerCode && cached.code === code) return cached.promise;
  const attempt = currentExternalLoginAttempt();
  if (!attempt || attempt.providerCode !== providerCode) throw new Error('缺少当前标签页的外部登录校验值，请重新登录');
  const promise = (async () => {
    try {
      const result = await exchangeExternalLogin(providerCode, code, attempt.verifier, attempt.clientCode);
      requireCurrentExternalLoginAttempt(attempt);
      let accepted: Promise<LoginResult> | undefined;
      return { returnPath: attempt.returnPath, accept(adopt: (result: LoginResult) => Promise<LoginResult>) {
        if (!accepted) accepted = Promise.resolve().then(() => { requireCurrentExternalLoginAttempt(attempt); clearExternalLoginAttempt(); return adopt(result); });
        return accepted;
      } };
    } catch (error) {
      if (currentExternalLoginAttempt()?.id === attempt.id) clearExternalLoginAttempt();
      if (error instanceof ApiError && error.code === 'AUTH_TENANT_GRANT_REQUIRED') throw new Error('用户尚未获得租户授权，请联系管理员配置后重新登录');
      throw new Error('外部登录失败或已失效，请重新发起登录');
    }
  })();
  cached = { providerCode, code, promise };
  return promise;
}

export async function externalLoginCallbackLoader({ request, params }: LoaderFunctionArgs) {
  const providerCode = params.provider;
  if (!providerCode) return { login: null, error: '缺少登录方式，请重新登录' };
  try { return { login: await loadExternalLoginCallback(providerCode, request.url), error: null }; }
  catch (error) { return { login: null, error: error instanceof Error ? error.message : '外部登录失败，请重新登录' }; }
}
