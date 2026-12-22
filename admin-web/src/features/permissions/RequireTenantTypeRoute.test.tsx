import { cleanup, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { RequireTenantTypeRoute } from './RequireTenantTypeRoute';
import type { TenantContext } from '../../shared/api/authTypes';

const authMock = vi.hoisted(() => ({
  tenantType: 'ADMIN' as TenantContext['tenantType'],
  isAuthenticated: true,
  isInitializing: false
}));

vi.mock('../auth/AuthProvider', () => ({
  useAuth: () => ({
    isAuthenticated: authMock.isAuthenticated,
    isInitializing: authMock.isInitializing,
    me: { tenant: { tenantId: '1', tenantCode: 'admin', tenantType: authMock.tenantType, tenantName: 'Admin', tenantVersion: '0' }, app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }
  })
}));

describe('RequireTenantTypeRoute', () => {
  beforeEach(() => {
    authMock.tenantType = 'ADMIN';
    authMock.isAuthenticated = true;
    authMock.isInitializing = false;
  });

  afterEach(() => {
    cleanup();
  });

  it('allows ADMIN tenant for BI management routes', () => {
    renderRoute('/bi/datasets');

    expect(screen.getByText('protected content')).toBeInTheDocument();
  });

  it('denies non-ADMIN tenant for BI management routes', () => {
    authMock.tenantType = 'ORGANIZATION';

    renderRoute('/bi/datasets');

    expect(screen.getByText('forbidden content')).toBeInTheDocument();
    expect(screen.queryByText('protected content')).not.toBeInTheDocument();
  });

  it('does not block dashboard viewer when the route is not wrapped by tenant guard', () => {
    authMock.tenantType = 'ORGANIZATION';

    render(
      <MemoryRouter initialEntries={['/dashboard/SALES']}>
        <Routes>
          <Route path="/dashboard/:dashboardCode" element={<div>viewer content</div>} />
        </Routes>
      </MemoryRouter>
    );

    expect(screen.getByText('viewer content')).toBeInTheDocument();
  });
});

function renderRoute(initialEntry: string) {
  render(
    <MemoryRouter initialEntries={[initialEntry]}>
      <Routes>
        <Route
          path="/bi/datasets"
          element={(
            <RequireTenantTypeRoute allowedTenantTypes={['ADMIN']}>
              <div>protected content</div>
            </RequireTenantTypeRoute>
          )}
        />
        <Route path="/forbidden" element={<div>forbidden content</div>} />
      </Routes>
    </MemoryRouter>
  );
}
