import { useSubmissionLock } from '@saasforge/platform-console';
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';

import type { LoginRequest } from '../../shared/api/authTypes';
import { ApiError } from '../../shared/api/httpClient';
import { useAuth } from './AuthProvider';
import { beginExternalLogin } from './externalLoginAttempt';
import { resolvePostLoginPath } from './tenantSwitchLanding';

type LoginAction = 'password' | 'external' | 'tenant';
type LoginProvider = { code: string; displayName: string; loginEntryCode?: string; tenantCode?: string };

export function useLoginActions(returnPath?: string) {
  const navigate = useNavigate();
  const { login, selectTenant, cancelTenantSelection, tenantSelection } = useAuth();
  const submission = useSubmissionLock();
  const [action, setAction] = useState<LoginAction>();
  const [error, setError] = useState<string>();
  const [selectedTenantId, setSelectedTenantId] = useState<string>();
  const [selectionExpired, setSelectionExpired] = useState(false);

  useEffect(() => {
    setSelectedTenantId(undefined);
    setSelectionExpired(false);
  }, [tenantSelection]);

  function submit(next: LoginAction, perform: () => Promise<void>) {
    // A second method must neither start another login nor take over the busy indicator.
    if (!submission.isLocked()) {
      setAction(next);
      setError(undefined);
    }
    return submission.run(perform);
  }

  function signIn(values: LoginRequest) {
    return submit('password', async () => {
      try {
        const result = await login(values);
        if (result.status === 'AUTHENTICATED') {
          navigate(resolvePostLoginPath(result.me, returnPath), { replace: true });
        }
      } catch (cause) {
        if (cause instanceof ApiError) {
          setError(cause.code === 'AUTH_CLIENT_ORIGIN_DENIED'
            ? '当前访问地址未登记为登录来源，请从已授权的地址登录。'
            : cause.kind === 'auth' ? '账号或密码不正确' : cause.message);
        } else {
          setError('登录失败');
        }
      }
    });
  }

  function signInWithExternal(provider: LoginProvider) {
    return submit('external', async () => {
      try {
      window.location.assign(await beginExternalLogin(provider.code, returnPath, provider.loginEntryCode));
      } catch {
        setError('外部登录入口暂不可用，请重新发起登录');
      }
    });
  }

  function enterTenant(tenantId: string) {
    return submit('tenant', async () => {
      try {
        const nextMe = await selectTenant(tenantId);
        navigate(resolvePostLoginPath(nextMe, returnPath), { replace: true });
      } catch (cause) {
        if (cause instanceof ApiError && cause.kind === 'auth') {
          setSelectionExpired(true);
          setError('本次租户选择已失效，请返回并重新登录。');
        } else if (cause instanceof ApiError && cause.kind === 'permission') {
          setError('当前无法进入此租户，请选择其他租户或联系管理员。');
        } else {
          setError('暂时无法进入此租户，请稍后重试。');
        }
      }
    });
  }

  function chooseTenant(tenantId: string) {
    setSelectedTenantId(tenantId);
    setError(undefined);
  }

  function returnToLogin() {
    if (submission.isLocked()) return;
    cancelTenantSelection();
    setError(undefined);
  }

  return {
    pending: submission.pending ? action : undefined,
    errorMessage: action === 'external' ? undefined : error,
    scanError: action === 'external' ? error : undefined,
    tenantSelection, selectedTenantId, selectionExpired,
    signIn, signInWithExternal, chooseTenant, enterTenant, returnToLogin
  };
}
