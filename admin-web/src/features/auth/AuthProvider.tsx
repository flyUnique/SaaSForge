import { reloadWithTenantMenuFocus, useTenantChangeGuard } from '@saasforge/platform-console';
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState
} from 'react';
import type { ReactNode } from 'react';

import {
  clearAuthSession,
  getAuthSessionRevision,
  getAuthSession,
  replaceAuthSession,
  subscribeAuthSession
} from '../../shared/api/authSessionStorage';
import type { StoredAuthSession } from '../../shared/api/authSessionStorage';
import {
  completeTenantSelection,
  fetchAuthMe,
  loginAdmin,
  logoutAdmin,
  switchTenant as requestTenantSwitch
} from '../../shared/api/authApi';
import type {
  AuthMeResponse,
  AuthTokenSession,
  LoginRequest,
  LoginResult,
  TenantContext,
  TenantSelectionLoginResponse
} from '../../shared/api/authTypes';
import {
  ApiError,
  pauseAuthenticatedRequests,
  StaleAuthSessionError
} from '../../shared/api/httpClient';
import { clearAuthMeSession, getAuthMeFromSession, setAuthMeSession } from './authMeSessionStorage';
import { reloadAuthenticatedApp } from './reloadAuthenticatedApp';
import { resolveTenantSwitchLandingPath } from './tenantSwitchLanding';
import { clearExternalLoginAttempt } from './externalLoginAttempt';
import { TenantSwitchBoundary } from './TenantSwitchBoundary';
import { useAvailableTenants } from './useAvailableTenants';

type AuthContextValue = {
  accessToken: string | null;
  sessionVersion: string | null;
  me: AuthMeResponse | null;
  tenantSelection: TenantSelectionLoginResponse | null;
  availableTenants: TenantContext[];
  isInitializing: boolean;
  recoveryFailure: 'unavailable' | 'permission' | null;
  retryRecovery: () => void;
  isSwitchingTenant: boolean;
  isAuthenticated: boolean;
  permissionsSet: Set<string>;
  rolesSet: Set<string>;
  acceptExternalLogin: (result: LoginResult) => Promise<LoginResult>;
  login: (request: LoginRequest) => Promise<LoginResult>;
  cancelTenantSelection: () => void;
  selectTenant: (tenantId: string) => Promise<AuthMeResponse>;
  loadAvailableTenants: () => Promise<TenantContext[]>;
  switchTenant: (tenantId: string) => Promise<void>;
  logout: () => void;
  refreshMe: () => Promise<AuthMeResponse | null>;
};

export const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const initialSession = getAuthSession();
  const [session, setSession] = useState<StoredAuthSession | null>(initialSession);
  const [me, setMe] = useState<AuthMeResponse | null>(
    () => getAuthMeFromSession(initialSession?.version)
  );
  const [tenantSelection, setTenantSelection] = useState<TenantSelectionLoginResponse | null>(null);
  const passwordAttempt = useRef(0);
  const advancePasswordAttempt = useCallback(() => ++passwordAttempt.current, []);
  const selectionIntent = useRef<{ id: symbol; value: TenantSelectionLoginResponse } | null>(null);
  const { availableTenants, loadAvailableTenants, clearAvailableTenants } = useAvailableTenants();
  const [isInitializing, setIsInitializing] = useState(Boolean(initialSession));
  const [isSwitchingTenant, setIsSwitchingTenant] = useState(false);
  const [preparingSwitch, setPreparingSwitch] = useState(false);
  const switching = useRef(false);
  const allowTenantChange = useTenantChangeGuard();
  const [recoveryFailure, setRecoveryFailure] = useState<AuthContextValue['recoveryFailure']>(null);
  const [recoveryAttempt, setRecoveryAttempt] = useState(0);
  const retryRecovery = useCallback(() => {
    initializedSessionVersion.current = null;
    setIsInitializing(true);
    setRecoveryAttempt(attempt => attempt + 1);
  }, []);
  const skipInitializationVersion = useRef<string | null>(null);
  const initializedSessionVersion = useRef<string | null>(null);
  const observedSessionVersion = useRef(initialSession?.version ?? null);
  const authMeReadEpoch = useRef(0);

  const clearLocalState = useCallback(() => {
    advancePasswordAttempt();
    selectionIntent.current = null;
    clearExternalLoginAttempt();
    clearAuthSession();
    clearAuthMeSession();
    setRecoveryFailure(null);
    setSession(null);
    setMe(null);
    setTenantSelection(null);
    clearAvailableTenants();
    setIsInitializing(false);
  }, [advancePasswordAttempt, clearAvailableTenants]);

  const logout = useCallback(() => {
    const refreshToken = getAuthSession()?.refreshToken;
    if (refreshToken) {
      void logoutAdmin(refreshToken).catch(() => undefined);
    }
    clearLocalState();
  }, [clearLocalState]);

  const applyIssuedSessionAndFetchMe = useCallback(async (nextSession: AuthTokenSession) => {
    selectionIntent.current = null;
    const resumeRequests = pauseAuthenticatedRequests();
    let storedVersion: string | null = null;
    try {
      const stored = replaceAuthSession({
        accessToken: nextSession.accessToken,
        accessTokenExpiresAt: nextSession.accessTokenExpiresAt,
        refreshToken: nextSession.refreshToken,
        refreshTokenExpiresAt: nextSession.refreshTokenExpiresAt,
        sessionId: nextSession.sessionId
      });
      storedVersion = stored.version;
      observedSessionVersion.current = stored.version;
      skipInitializationVersion.current = stored.version;
      clearAuthMeSession();
      setRecoveryFailure(null);
      setSession(stored);
      setMe(null);
      setTenantSelection(null);
      const nextMe = await fetchAuthMe(true);
      if (getAuthSession()?.version !== stored.version) {
        throw new StaleAuthSessionError();
      }
      setAuthMeSession(nextMe, stored.version);
      setMe(nextMe);
      return nextMe;
    } catch (error) {
      if (!(error instanceof StaleAuthSessionError)
        && storedVersion
        && getAuthSession()?.version === storedVersion) {
        clearLocalState();
      }
      throw error;
    } finally {
      resumeRequests();
    }
  }, [clearLocalState]);

  const acceptExternalLogin = useCallback(async (result: LoginResult): Promise<LoginResult> => {
    advancePasswordAttempt();
    if (result.status === 'AUTHENTICATED') {
      const nextMe = await applyIssuedSessionAndFetchMe(result.session);
      return { ...result, me: nextMe };
    }
    selectionIntent.current = { id: Symbol('tenant-selection'), value: result };
    setTenantSelection(result);
    return result;
  }, [advancePasswordAttempt, applyIssuedSessionAndFetchMe]);

  const login = useCallback(async (request: LoginRequest) => {
    selectionIntent.current = null;
    setTenantSelection(null);
    clearExternalLoginAttempt();
    const attempt = advancePasswordAttempt();
    const revision = getAuthSessionRevision();
    const result = await loginAdmin(request);
    if (attempt !== passwordAttempt.current || revision !== getAuthSessionRevision()) {
      throw new StaleAuthSessionError();
    }
    return acceptExternalLogin(result);
  }, [acceptExternalLogin, advancePasswordAttempt]);

  const cancelTenantSelection = useCallback(() => { selectionIntent.current = null; setTenantSelection(null); }, []);

  const selectTenant = useCallback(async (tenantId: string) => {
    const intent = selectionIntent.current;
    if (!intent) throw new Error('tenant selection is not pending');
    const revision = getAuthSessionRevision();
    const nextSession = await completeTenantSelection(intent.value.selectionToken, tenantId);
    if (selectionIntent.current?.id !== intent.id || getAuthSessionRevision() !== revision) throw new StaleAuthSessionError();
    return applyIssuedSessionAndFetchMe(nextSession);
  }, [applyIssuedSessionAndFetchMe]);

  const refreshMe = useCallback(async () => {
    const current = getAuthSession();
    if (!current) {
      return null;
    }
    const epoch = ++authMeReadEpoch.current;
    try {
      const nextMe = await fetchAuthMe();
      if (authMeReadEpoch.current !== epoch || getAuthSession()?.version !== current.version) {
        return null;
      }
      setAuthMeSession(nextMe, current.version);
      setMe(nextMe);
      return nextMe;
    } catch (error) {
      if (getAuthSession()?.version !== current.version) {
        return null;
      }
      if (error instanceof StaleAuthSessionError) {
        return null;
      }
      if (error instanceof ApiError && error.kind === 'auth') {
        logout();
        return null;
      }
      throw error;
    }
  }, [logout]);

  const reloadPauses = useRef(new Set<() => void>());
  useEffect(() => {
    const pauses = reloadPauses.current;
    return () => {
      advancePasswordAttempt();
      pauses.forEach((resume) => resume());
      pauses.clear();
    };
  }, [advancePasswordAttempt]);

  const switchTenant = useCallback(async (tenantId: string) => {
    const owner = session?.version;
    if (!owner || !me || tenantId === me.tenant.tenantId || switching.current) return;
    switching.current = true;
    let resumeRequests: (() => void) | undefined;
    try {
      const target = availableTenants.find(tenant => tenant.tenantId === tenantId);
      if (allowTenantChange && !await allowTenantChange(target?.tenantName ?? undefined)) return;
      if (getAuthSession()?.version !== owner) return;
      // Keep the old editor mounted and inert until the server has issued a replacement.
      setPreparingSwitch(true);
      const request = requestTenantSwitch(tenantId);
      resumeRequests = pauseAuthenticatedRequests();
      reloadPauses.current.add(resumeRequests);
      const issuedSession = await request;
      if (getAuthSession()?.version !== owner) throw new StaleAuthSessionError();
      const replacement = replaceAuthSession({
        accessToken: issuedSession.accessToken,
        accessTokenExpiresAt: issuedSession.accessTokenExpiresAt,
        refreshToken: issuedSession.refreshToken,
        refreshTokenExpiresAt: issuedSession.refreshTokenExpiresAt,
        sessionId: issuedSession.sessionId
      });
      setIsSwitchingTenant(true);
      clearAuthMeSession();
      setMe(null);
      clearAvailableTenants();
      setSession(replacement);
      let nextPath = '/';
      try {
        const nextMe = await fetchAuthMe(true);
        const { pathname, search, hash } = window.location;
        nextPath = resolveTenantSwitchLandingPath(`${pathname}${search}${hash}`, nextMe);
      } catch {
        // Retry from home so the replacement session cannot reopen an old tenant detail.
      }
      if (getAuthSession()?.version !== replacement.version) throw new StaleAuthSessionError();
      reloadWithTenantMenuFocus(replacement.version, () => reloadAuthenticatedApp(nextPath));
    } catch (error) {
      // The target may no longer be available. Re-read choices without resetting
      // the current page or invalidating a newer session's directory.
      if (resumeRequests && getAuthSession()?.version === owner) clearAvailableTenants();
      resumeRequests?.();
      if (resumeRequests) reloadPauses.current.delete(resumeRequests);
      setIsSwitchingTenant(false);
      throw error;
    } finally {
      switching.current = false;
      setPreparingSwitch(false);
    }
  }, [allowTenantChange, availableTenants, clearAvailableTenants, me, session?.version]);

  useEffect(() => subscribeAuthSession((nextSession) => {
    if (!nextSession || observedSessionVersion.current !== nextSession.version) {
      selectionIntent.current = null;
      clearExternalLoginAttempt();
      setTenantSelection(null);
    }
    observedSessionVersion.current = nextSession?.version ?? null;
    setSession((current) => {
      if (current?.version === nextSession?.version) {
        return nextSession;
      }
      clearAuthMeSession();
      setRecoveryFailure(null);
      setMe(null);
      clearAvailableTenants();
      setIsInitializing(Boolean(nextSession));
      return nextSession;
    });
  }), [clearAvailableTenants]);

  useEffect(() => {
    if (!session) {
      initializedSessionVersion.current = null;
      setIsInitializing(false);
      return;
    }
    if (skipInitializationVersion.current === session.version) {
      skipInitializationVersion.current = null;
      initializedSessionVersion.current = session.version;
      setIsInitializing(false);
      return;
    }
    let active = true;
    if (initializedSessionVersion.current !== session.version) {
      setIsInitializing(true);
    }
    refreshMe()
      .then(profile => {
        if (active && profile) setRecoveryFailure(null);
      })
      .catch(error => {
        if (!active || getAuthSession()?.version !== session.version) return;
        const denied = error instanceof ApiError && error.kind === 'permission';
        // A routine token rotation should preserve a confirmed editor during a network blip.
        if (!denied && initializedSessionVersion.current === session.version) return;
        clearAuthMeSession();
        setMe(null);
        setRecoveryFailure(denied ? 'permission' : 'unavailable');
      })
      .finally(() => {
        if (active && getAuthSession()?.version === session.version) {
          initializedSessionVersion.current = session.version;
          setIsInitializing(false);
        }
      });
    return () => {
      active = false;
    };
  }, [refreshMe, session, recoveryAttempt]);

  const permissionsSet = useMemo(() => new Set(me?.permissionCodes ?? []), [me?.permissionCodes]);
  const rolesSet = useMemo(() => new Set(me?.roleCodes ?? []), [me?.roleCodes]);
  const value = useMemo<AuthContextValue>(() => ({
    accessToken: session?.accessToken ?? null,
    sessionVersion: session?.version ?? null,
    me,
    tenantSelection,
    availableTenants,
    isInitializing,
    recoveryFailure,
    retryRecovery,
    isSwitchingTenant,
    isAuthenticated: Boolean(session && me),
    permissionsSet,
    rolesSet,
    login,
    acceptExternalLogin,
    selectTenant,
    cancelTenantSelection,
    loadAvailableTenants,
    switchTenant,
    logout,
    refreshMe
  }), [
    acceptExternalLogin, availableTenants, isInitializing, isSwitchingTenant, loadAvailableTenants, login, logout, me,
    permissionsSet, recoveryFailure, refreshMe, retryRecovery, rolesSet, selectTenant, cancelTenantSelection, session, switchTenant, tenantSelection
  ]);

  return <AuthContext.Provider value={value}>
    <TenantSwitchBoundary pending={preparingSwitch}>{children}</TenantSwitchBoundary>
  </AuthContext.Provider>;
}

export function useAuth() {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within AuthProvider');
  }
  return context;
}
