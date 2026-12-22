import type { LoaderFunctionArgs } from 'react-router-dom';
import type { LoginResult } from '../../../shared/api/authTypes';
import { ApiError } from '../../../shared/api/httpClient';
import { exchangeDingtalkLogin } from '../../../shared/api/authApi';
import { clearDingtalkAttempt, currentDingtalkAttempt, requireCurrentDingtalkAttempt } from './dingtalkLoginAttempt';
export type LoadedDingtalkLogin = { returnPath?: string; accept: (adopt: (result: LoginResult) => Promise<LoginResult>) => Promise<LoginResult> };
let cached: { code: string; promise: Promise<LoadedDingtalkLogin> } | undefined;
export async function loadDingtalkCallback(url: string): Promise<LoadedDingtalkLogin> {
  const parsed = new URL(url), code = parsed.searchParams.get('code');
  if (typeof window !== 'undefined' && window.location.pathname === '/login/dingtalk/callback') window.history.replaceState(window.history.state, '', '/login/dingtalk/callback');
  if (!code || !/^[A-Za-z0-9_-]{43}$/.test(code) || Array.from(parsed.searchParams.entries()).length !== 1) throw new Error('扫码回调无效，请重新登录');
  if (cached?.code === code) return cached.promise;
  const attempt = currentDingtalkAttempt();
  if (!attempt) throw new Error('缺少当前标签页的扫码验证值，请重新登录');
  const promise = (async () => {
    try {
      const result = await exchangeDingtalkLogin(code, attempt.verifier, attempt.clientCode); requireCurrentDingtalkAttempt(attempt);
      let accepted: Promise<LoginResult> | undefined;
      return { returnPath: attempt.returnPath, accept(adopt: (result: LoginResult) => Promise<LoginResult>) {
        if (!accepted) {
          accepted = Promise.resolve().then(() => { requireCurrentDingtalkAttempt(attempt); clearDingtalkAttempt(); return adopt(result); });
        }
        return accepted;
      } };
    } catch (error) {
      if (currentDingtalkAttempt()?.id === attempt.id) clearDingtalkAttempt();
      if (error instanceof ApiError && error.code === 'AUTH_TENANT_GRANT_REQUIRED') throw new Error('用户尚未获得租户授权，请联系管理员配置后重新登录');
      throw new Error('扫码登录失败或已失效，请重新发起登录');
    }
  })();
  cached = { code, promise }; return promise;
}
export async function dingtalkCallbackLoader({ request }: LoaderFunctionArgs) {
  try { return { login: await loadDingtalkCallback(request.url), error: null }; }
  catch (error) { return { login: null, error: error instanceof Error ? error.message : '扫码登录失败，请重新登录' }; }
}
