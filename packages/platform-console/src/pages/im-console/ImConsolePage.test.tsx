import { cleanup, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

import { fixtures } from '../../entities/im/fixtures.test-support';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import { clearAuthSession, replaceAuthSession } from '../../shared/api/authSessionStorage';
import type { PlatformConsoleAuthState } from '../../types';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { ImConsolePage } from './ImConsolePage';

beforeEach(() => {
  replaceAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
});
afterEach(() => { cleanup(); clearAuthSession(); vi.unstubAllGlobals(); });

it.each(['app', 'tenant', 'principalId', 'principalType', 'authMethod', 'permissions', 'roles', 'dataScopes', 'primaryOrgId', 'orgIds', 'positionIds'])('clears prior conversation state and reauthorizes when %s changes within the same session', async (change) => {
  const auth: PlatformConsoleAuthState = {
    me: {
      app: { appId: '7', appCode: 'app-7', appName: 'App 7', appVersion: '0' },
      tenant: { tenantId: '8', tenantCode: 'tenant-8', tenantName: 'Tenant 8', tenantType: 'ORGANIZATION', tenantVersion: '0' },
      principal: { principalType: 'SYS_USER', principalId: '9', displayName: 'Reader', userType: 'INTERNAL' },
      roleCodes: [], permissionCodes: ['im:conversation:read'], dataScopes: [{ resourceCode: 'im', scopeType: 'ALL', bindingId: null }],
      primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER'
    },
    sessionVersion: 'same-session', availableTenants: [], permissionsSet: new Set(['im:conversation:read']), rolesSet: new Set(),
    logout: () => {}, isInitializing: false, isSwitchingTenant: false, isAuthenticated: true,
    loadAvailableTenants: async () => [], switchTenant: async () => {}, refreshMe: async () => auth.me!
  };
  let currentScope = true;
  const fetcher = vi.fn(async (input: string) => {
    const path = new URL(input, 'http://localhost').pathname;
    const data = path.endsWith('/availability') ? { ...fixtures.availability, enabled: true, canRead: true }
      : path.endsWith('/read-state') ? { conversationId: fixtures.conversation.id, readSequence: '0', latestVisibleSequence: '0', unreadCount: '0' }
        : currentScope ? [fixtures.conversation] : [];
    return new Response(JSON.stringify({ success: true, data }));
  });
  vi.stubGlobal('fetch', fetcher);
  const view = render(<PlatformConsoleAuthProvider auth={auth}><ImConsolePage /></PlatformConsoleAuthProvider>);
  await screen.findByRole('button', { name: '打开会话 · 740993' });
  currentScope = false;
  const next = { ...auth, me: { ...auth.me! } };
  if (change === 'app') next.me.app = { ...auth.me!.app!, appId: '10' };
  if (change === 'tenant') next.me.tenant = { ...auth.me!.tenant, tenantId: '11' };
  if (change === 'principalId') next.me.principal = { ...auth.me!.principal, principalId: '12' };
  if (change === 'principalType') next.me.principal = { ...auth.me!.principal, principalType: 'CUSTOMER' };
  if (change === 'authMethod') next.me.authMethod = 'API_KEY';
  if (change === 'primaryOrgId') next.me.primaryOrgId = '13';
  if (change === 'orgIds') next.me.orgIds = ['14'];
  if (change === 'positionIds') next.me.positionIds = ['15'];
  if (change === 'permissions') next.permissionsSet = new Set(['im:conversation:read', 'im:message:cancel']);
  if (change === 'roles') next.rolesSet = new Set(['SUPPORT']);
  if (change === 'dataScopes') next.me.dataScopes = [{ resourceCode: 'im', scopeType: 'SELF', bindingId: null }];
  view.rerender(<PlatformConsoleAuthProvider auth={next}><ImConsolePage /></PlatformConsoleAuthProvider>);
  await waitFor(() => expect(screen.queryByRole('button', { name: '打开会话 · 740993' })).not.toBeInTheDocument());
  expect(fetcher.mock.calls.filter(([url]) => url.includes('/im/availability'))).toHaveLength(2);
  expect(fetcher.mock.calls.every(([url]) => !url.includes('/knowledge/') && !url.includes('/agent-evaluations/'))).toBe(true);
});
