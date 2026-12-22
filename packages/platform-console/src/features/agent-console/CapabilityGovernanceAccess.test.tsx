import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { PlatformConsoleAuthProvider } from '../auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import { CapabilitiesPanel } from './AgentManagementPanels';
afterEach(cleanup);
it('requires manage permission even in an administrator tenant and never offers staging outside it', () => {
  const list = { items: [], loading: false, refresh: vi.fn(), loadMore: vi.fn() };
  const auth = (permissions: string[], tenantType = 'ADMIN'): PlatformConsoleAuthState => ({
    me: { app: { appId: '2', appCode: 'test', appName: 'Test', appVersion: '0' }, tenant: { tenantId: '9', tenantType, tenantCode: 'test', tenantName: 'Test', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const } as PlatformConsoleAuthState['me'],
    sessionVersion: 'one', permissionsSet: new Set(permissions), rolesSet: new Set(), isAuthenticated: true, isInitializing: false,
    isSwitchingTenant: false, availableTenants: [], logout: vi.fn(), loadAvailableTenants: vi.fn(), switchTenant: vi.fn(), refreshMe: vi.fn()
  });
  const panel = (state: PlatformConsoleAuthState) => <PlatformConsoleAuthProvider auth={state}><CapabilitiesPanel list={list} models={list} metadataScope="APP" onScope={vi.fn()} /></PlatformConsoleAuthProvider>;
  const view = render(panel(auth(['agent:capability:read'])));
  expect(screen.queryByRole('button', { name: '暂存能力版本' })).not.toBeInTheDocument();
  view.rerender(panel(auth(['agent:capability:manage'])));
  expect(screen.getByRole('button', { name: '暂存能力版本' })).toBeInTheDocument();
  view.rerender(panel(auth(['agent:capability:manage'], 'ORGANIZATION')));
  expect(screen.queryByRole('button', { name: '暂存能力版本' })).not.toBeInTheDocument();
});
