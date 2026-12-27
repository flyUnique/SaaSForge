import { useCallback, useMemo, useRef, useState, type ContextType, type ReactNode } from 'react';
import { useTenantChangeGuard } from '@saasforge/platform-console';
import { clearAuthSession, getAuthSessionVersion, setAuthSession } from '../src/shared/api/authSessionStorage';
import { useAvailableTenants } from '../src/features/auth/useAvailableTenants';
import { TenantSwitchBoundary } from '../src/features/auth/TenantSwitchBoundary';
import { AuthContext } from '../src/features/auth/AuthProvider';
import type { AuthMeResponse, TenantContext, TenantSelectionLoginResponse } from '../src/shared/api/authTypes';
import { ApiError } from '../src/shared/api/httpClient';
import { tenantSelection } from './mocks/externalLogin';
import { matchesDemoPassword, resetDemo, selectDemoTenant } from './mocks/session';

import { consoleApp, demoAdminUserId } from './mocks/tenants';

function demoMe(tenant: TenantContext): AuthMeResponse {
  const { displayName, roleCodes, permissionCodes } = selectDemoTenant(tenant.tenantId);
  return {
    tenant,
    app: consoleApp,
    principal: { principalType: 'SYS_USER', principalId: demoAdminUserId, displayName, userType: 'INTERNAL' },
    roleCodes,
    permissionCodes,
    dataScopes: [],
    primaryOrgId: null,
    orgIds: [],
    positionIds: [],
    authMethod: 'BEARER',
    traceId: null
  };
}

function tenantById(tenants: TenantContext[], id: string) {
  const tenant = tenants.find((item) => item.tenantId === id);
  if (!tenant) throw new Error('请选择本次登录租户');
  return tenant;
}

function startSession(tenant: TenantContext) {
  const me = demoMe(tenant);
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
  return { me, version };
}

// Use the production forms and navigation guards without creating an access token,
// storing a password or touching the admin application's authenticated session.
export function SessionProvider({ children, linkedTenant }: { children: ReactNode; linkedTenant?: TenantContext }) {
  const [session, setSession] = useState(() => (linkedTenant ? startSession(linkedTenant) : undefined));
  const [selection, setSelection] = useState<TenantSelectionLoginResponse | null>(null);
  const allowChange = useTenantChangeGuard();
  const switching = useRef(false);
  const [preparingSwitch, setPreparingSwitch] = useState(false);
  const { availableTenants, loadAvailableTenants, clearAvailableTenants } = useAvailableTenants();
  const enter = useCallback(
    (tenant: TenantContext) => {
      const next = startSession(tenant);
      clearAvailableTenants();
      setSelection(null);
      setSession(next);
      return next.me;
    },
    [clearAvailableTenants]
  );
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
      availableTenants,
      loadAvailableTenants,
      async refreshMe() {
        if (!session || getAuthSessionVersion() !== session.version) return null;
        const me = demoMe(session.me.tenant);
        setSession({ ...session, me });
        return me;
      },
      async login({ account, password }) {
        if (account.trim() !== 'admin' || !(await matchesDemoPassword(password)))
          throw new ApiError('auth', '账号或密码不正确', 401);
        const result = tenantSelection();
        setSelection(result);
        return result;
      },
      async acceptExternalLogin(result) {
        if (result.status !== 'TENANT_SELECTION_REQUIRED') throw new Error('请重新登录');
        setSelection(result);
        return result;
      },
      cancelTenantSelection() {
        setSelection(null);
      },
      async selectTenant(id) {
        if (!selection || Date.now() >= Date.parse(selection.selectionTokenExpiresAt)) throw new Error('请重新登录');
        return enter(tenantById(selection.tenants, id));
      },
      async switchTenant(id) {
        if (!session || id === session.me.tenant.tenantId || switching.current) return;
        switching.current = true;
        try {
          const target = tenantById(availableTenants, id);
          if (allowChange && !(await allowChange(target.tenantName ?? undefined))) return;
          if (getAuthSessionVersion() !== session.version) return;
          setPreparingSwitch(true);
          const current = await loadAvailableTenants();
          if (getAuthSessionVersion() === session.version) enter(tenantById(current, id));
        } finally {
          setPreparingSwitch(false);
          switching.current = false;
        }
      },
      logout() {
        clearAuthSession();
        resetDemo();
        clearAvailableTenants();
        setSession(undefined);
        setSelection(null);
      }
    }),
    [session, selection, enter, allowChange, availableTenants, loadAvailableTenants, clearAvailableTenants]
  );
  return (
    <AuthContext.Provider value={auth}>
      <TenantSwitchBoundary pending={preparingSwitch}>{children}</TenantSwitchBoundary>
    </AuthContext.Provider>
  );
}
