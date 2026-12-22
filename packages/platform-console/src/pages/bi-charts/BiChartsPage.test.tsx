import { MemoryRouter } from 'react-router-dom';
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantId: '9', tenantType: 'ADMIN' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'test-session', rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set<string>(), isAuthenticated: true }) }));
import { cleanup, screen } from '@testing-library/react';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import type { ReactNode } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import * as biApi from '../../shared/api/biApi';
import { BiChartsPage } from './BiChartsPage';

vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode | ((allowed: boolean) => ReactNode) }) => (
    <>{typeof children === 'function' ? children(true) : children}</>
  )
}));

describe('BiChartsPage direct resource management', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); });

  it('keeps chart creation and published version facts without dashboard guidance', async () => {
    vi.spyOn(biApi, 'listCharts').mockResolvedValue({
      items: [{
        chartId: '101', code: 'sales-chart', name: '销售图表', enabled: true,
        currentPublishedVersionId: '201', versionNo: '7'
      }],
      total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false
    });

    render(<MemoryRouter><BiChartsPage /></MemoryRouter>);

    expect(await screen.findByText('销售图表')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: '创建看板' })).not.toBeInTheDocument();
    expect(screen.queryByText(/下一步/)).not.toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: '新增图表' })).toHaveLength(1);
    expect(screen.getByText('201')).toBeInTheDocument();
    expect(screen.queryByText('7')).not.toBeInTheDocument();
  });
});
