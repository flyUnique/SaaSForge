import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import { parseAuthContext } from '../../shared/api/authApi';
import { clearAuthSession, replaceAuthSession } from '../../shared/api/authSessionStorage';
import type { AuthMeResponse } from '../../shared/api/authTypes';
import type { PlatformConsoleAuthState } from '../../types';
import { ImOperationsPage } from './ImOperationsPage';

const denied = '当前没有会话运营权限或 IM ALL 数据范围';
const fetchBoundary = vi.fn(async (input: string) => {
  const path = new URL(input, 'http://localhost').pathname;
  if (path.endsWith('/im/availability')) return new Response(JSON.stringify({ success: true, data: {
    ...fixtures.availability, enabled: true, canRead: true, canReadDiagnostics: true
  } }));
  if (path.endsWith('/im/conversations')) return new Response(JSON.stringify({ success: true, data: [] }));
  throw new Error(`Unexpected request: ${input}`);
});

beforeEach(() => {
  sessionStorage.clear();
  replaceAuthSession({ accessToken: 'im-operations-fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  fetchBoundary.mockClear();
  vi.stubGlobal('fetch', fetchBoundary);
});
afterEach(() => { cleanup(); clearAuthSession(); vi.unstubAllGlobals(); });

function show(overrides: Partial<AuthMeResponse> = {}, isAuthenticated = true) {
  const me = { ...parseAuthContext({ tenant: { tenantId: '8', tenantCode: 'tenant-8', tenantType: 'PLATFORM', tenantName: 'Tenant 8', tenantVersion: '0' }, app: { appId: '7', appCode: 'app-7', appName: 'App 7', appVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '9', displayName: 'Operator', userType: 'INTERNAL' }, roleCodes: ['OPERATOR'], permissionCodes: ['im:conversation:read', 'im:diagnostic:read'], dataScopes: [{ resourceCode: 'im', scopeType: 'ALL', bindingId: null }], orgIds: [], positionIds: [], primaryOrgId: null, traceId: null, authMethod: 'BEARER' as const }), ...overrides };
  const auth: PlatformConsoleAuthState = {
    me, sessionVersion: 'fixture-session', availableTenants: [], permissionsSet: new Set(me.permissionCodes),
    rolesSet: new Set(me.roleCodes), logout: () => undefined, isInitializing: false, isSwitchingTenant: false,
    isAuthenticated, loadAvailableTenants: async () => [], switchTenant: async () => undefined,
    refreshMe: async () => me
  };
  render(<PlatformConsoleAuthProvider auth={auth}><ImOperationsPage /></PlatformConsoleAuthProvider>);
}

describe('IM operations page authorization', () => {
  it('loads the current operations list for an ordinary user with both API grants and im ALL', async () => {
    show();
    expect(await screen.findByText('暂无指派给你的人工会话')).toBeTruthy();
    expect(screen.queryByRole('button', { name: '加载更多会话' })).toBeNull();
  });
  it('uses server SUPER_ADMIN scope semantics with empty explicit scopes and grants', async () => {
    show({ roleCodes: ['SUPER_ADMIN'], permissionCodes: [], dataScopes: [] });
    expect(await screen.findByText('暂无指派给你的人工会话')).toBeTruthy();
    expect(screen.queryByRole('button', { name: '加载更多会话' })).toBeNull();
  });
  it.each(['im:conversation:read', 'im:diagnostic:read'])('requires ordinary-user API permission %s', permission => {
    show({ permissionCodes: ['im:conversation:read', 'im:diagnostic:read'].filter(value => value !== permission) });
    expect(screen.getByText(denied)).toBeTruthy(); expect(fetchBoundary).not.toHaveBeenCalled();
  });
  it.each([
    { dataScopes: [] }, { dataScopes: [{ resourceCode: 'im', scopeType: 'SELF' as const, bindingId: null }] }, { dataScopes: [{ resourceCode: 'agent:evaluation', scopeType: 'ALL' as const, bindingId: null }] }
  ])('requires exact im ALL for an ordinary user (%j)', ({ dataScopes }) => {
    show({ dataScopes });
    expect(screen.getByRole('heading', { level: 1, name: '会话运营' })).toBeVisible();
    expect(screen.getByText(denied)).toBeTruthy(); expect(fetchBoundary).not.toHaveBeenCalled();
  });
  it.each([undefined, { appId: '', appCode: 'invalid', appName: 'Invalid App', appVersion: '0' }])('requires a valid current App even for SUPER_ADMIN (%j)', app => {
    show({ roleCodes: ['SUPER_ADMIN'], app });
    expect(screen.getByText(denied)).toBeTruthy(); expect(fetchBoundary).not.toHaveBeenCalled();
  });
  it('denies a stale unauthenticated SUPER_ADMIN identity', () => {
    show({ roleCodes: ['SUPER_ADMIN'] }, false);
    expect(screen.getByText(denied)).toBeTruthy(); expect(fetchBoundary).not.toHaveBeenCalled();
  });
});
