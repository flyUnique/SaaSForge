import { useCallback, useMemo, useState, type ContextType, type ReactNode } from 'react';
import { useTenantChangeGuard } from '@saasforge/platform-console';
import { clearAuthSession, setAuthSession } from '../src/shared/api/authSessionStorage';
import { AuthContext } from '../src/features/auth/AuthProvider';
import type { AuthMeResponse, TenantContext, TenantSelectionLoginResponse } from '../src/shared/api/authTypes';
import { ApiError } from '../src/shared/api/httpClient';
import { matchesDemoPassword, resetDemo, selectDemoTenant } from './mocks/session';

import { demoAdminUserId, demoTenants as tenants } from './mocks/tenants';

function demoMe(tenant: TenantContext): AuthMeResponse {
  return {
    tenant,
    app: { appId: '10', appCode: 'demo', appName: '管理后台', appVersion: '1' },
    principal: { principalType: 'SYS_USER', principalId: demoAdminUserId, displayName: '常飞', userType: 'INTERNAL' },
    roleCodes: ['SUPER_ADMIN'],
    permissionCodes: selectDemoTenant(tenant.tenantId),
    dataScopes: [],
    primaryOrgId: null,
    orgIds: [],
    positionIds: [],
    authMethod: 'BEARER',
    traceId: null
  };
}

function tenantById(id: string) {
  const tenant = tenants.find((item) => item.tenantId === id);
  if (!tenant) throw new Error('请选择本次登录租户');
  return tenant;
}

// Use the production forms and navigation guards without creating an access token,
// storing a password or touching the admin application's authenticated session.
export function SessionProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<{ me: AuthMeResponse; version: string }>();
  const [selection, setSelection] = useState<TenantSelectionLoginResponse | null>(null);
  const allowChange = useTenantChangeGuard();
  const enter = useCallback((tenant: TenantContext) => {
    const me = demoMe(tenant);
    setSelection(null);
    const version = crypto.randomUUID();
    const expiresAt = new Date(Date.now() + 86400000).toISOString();
    setAuthSession({
      version,
      accessToken: '',
      refreshToken: '',
      sessionId: version,
      accessTokenExpiresAt: expiresAt,
      refreshTokenExpiresAt: expiresAt
    });
    setSession({ me, version });
    return me;
  }, []);
  const auth = useMemo<NonNullable<ContextType<typeof AuthContext>>>(
    () => ({
      accessToken: null,
      me: session?.me ?? null,
      sessionVersion: session?.version ?? null,
      tenantSelection: selection,
      isAuthenticated: Boolean(session),
      isInitializing: false,
      recoveryFailure: null,
      retryRecovery() {},
      isSwitchingTenant: false,
      rolesSet: new Set(session?.me.roleCodes),
      permissionsSet: new Set(session?.me.permissionCodes),
      availableTenants: session ? tenants : [],
      async loadAvailableTenants() {
        return tenants;
      },
      async refreshMe() {
        return session?.me ?? null;
      },
      async login({ account, password }) {
        if (account.trim() !== 'admin' || !(await matchesDemoPassword(password)))
          throw new ApiError('auth', '账号或密码不正确', 401);
        const result: TenantSelectionLoginResponse = {
          status: 'TENANT_SELECTION_REQUIRED',
          selectionToken: crypto.randomUUID(),
          selectionTokenExpiresAt: new Date(Date.now() + 300000).toISOString(),
          tenants
        };
        setSelection(result);
        return result;
      },
      async acceptExternalLogin() {
        throw new Error('外部登录尝试已失效，请重新登录');
      },
      cancelTenantSelection() {
        setSelection(null);
      },
      async selectTenant(id) {
        if (!selection || Date.now() >= Date.parse(selection.selectionTokenExpiresAt)) throw new Error('请重新登录');
        return enter(tenantById(id));
      },
      async switchTenant(id) {
        if (!session || id === session.me.tenant.tenantId) return;
        const target = tenantById(id);
        if (!allowChange || (await allowChange(target.tenantName ?? undefined))) enter(target);
      },
      logout() {
        clearAuthSession();
        resetDemo();
        setSession(undefined);
        setSelection(null);
      }
    }),
    [session, selection, enter, allowChange]
  );
  return <AuthContext.Provider value={auth}>{children}</AuthContext.Provider>;
}
