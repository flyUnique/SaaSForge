import { cleanup, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';

import type { BiDashboardDefinition } from '@saasforge/platform-console';
import { DashboardPage } from './DashboardPage';

const biApiMock = vi.hoisted(() => ({
  listPublishedDashboards: vi.fn()
}));

const permissionMock = vi.hoisted(() => ({
  usePermission: vi.fn()
}));

vi.mock('@saasforge/platform-console', async () => ({
  ...await vi.importActual<object>('@saasforge/platform-console'),
  ...biApiMock
}));
vi.mock('../../features/permissions/usePermission', () => permissionMock);

describe('DashboardPage', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
    permissionMock.usePermission.mockReturnValue(false);
  });

  it('announces loading while the published dashboard list is pending', () => {
    biApiMock.listPublishedDashboards.mockReturnValue(new Promise(() => undefined));
    renderWithRoutes('/dashboard');
    expect(screen.getByRole('status')).toHaveTextContent('正在加载看板');
    expect(screen.queryByText('暂无已发布看板')).not.toBeInTheDocument();
  });

  it('removes fixtures and shows an honest empty state', async () => {
    permissionMock.usePermission.mockReturnValue(true);
    biApiMock.listPublishedDashboards.mockResolvedValue([]);

    renderWithRoutes('/dashboard');

    expect(await screen.findByText('暂无已发布看板')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '进入 BI 看板管理' })).toHaveAttribute('href', '/platform/bi/dashboards');
    expect(screen.queryByText('今日新增' + '订单')).not.toBeInTheDocument();
    expect(screen.queryByText('待审核 ' + 'KYC')).not.toBeInTheDocument();
    expect(screen.queryByText('待确认' + '回单')).not.toBeInTheDocument();
    expect(screen.queryByText('服务中' + '订单')).not.toBeInTheDocument();
    expect(screen.queryByText('后台待办')).not.toBeInTheDocument();
  });

  it('replaces /dashboard with the default or first published dashboard', async () => {
    biApiMock.listPublishedDashboards.mockResolvedValue([
      publishedDashboard({ dashboardCode: 'SECOND', isDefault: false, displayOrder: 2 }),
      publishedDashboard({ dashboardCode: 'DEFAULT', isDefault: true, displayOrder: 10 })
    ]);

    renderWithRoutes('/dashboard');

    await waitFor(() => expect(screen.getByTestId('location')).toHaveTextContent('/dashboard/DEFAULT'));
  });

  it('keeps a retryable page error instead of falling back to fake data', async () => {
    const user = userEvent.setup();
    biApiMock.listPublishedDashboards
      .mockRejectedValueOnce(new Error('network'))
      .mockResolvedValueOnce([]);

    renderWithRoutes('/dashboard');

    expect(await screen.findByText('看板列表加载失败')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '重试' }));
    expect(await screen.findByText('暂无已发布看板')).toBeInTheDocument();
    expect(screen.queryByText('今日新增' + '订单')).not.toBeInTheDocument();
  });

  it('shows the real dashboard list load error when parsing fails', async () => {
    biApiMock.listPublishedDashboards.mockRejectedValueOnce(new Error('Invalid BI dashboard definition'));

    renderWithRoutes('/dashboard');

    expect(await screen.findByText('看板列表加载失败')).toBeInTheDocument();
    expect(screen.getByText('Invalid BI dashboard definition')).toBeInTheDocument();
  });
});

function renderWithRoutes(initialPath: string) {
  return render(
    <MemoryRouter initialEntries={[initialPath]}>
      <Routes>
        <Route path="/dashboard" element={<><DashboardPage /><LocationProbe /></>} />
        <Route path="/dashboard/:dashboardCode" element={<LocationProbe />} />
      </Routes>
    </MemoryRouter>
  );
}

function LocationProbe() {
  const location = useLocation();
  return <span data-testid="location">{location.pathname}</span>;
}

function publishedDashboard(overrides: Partial<BiDashboardDefinition> = {}): BiDashboardDefinition {
  return {
    dashboardId: '701',
    dashboardCode: 'SALES',
    dashboardName: 'Sales Dashboard',
    dashboardVersionId: '801',
    revisionNo: 3,
    title: 'Sales Dashboard',
    layout: { gridColumns: 12, rowHeight: 32, gridGap: 8 },
    widgets: [],
    filters: [],
    filterBindings: [],
    chartsByWidgetKey: {},
    isDefault: false,
    displayOrder: 10,
    ...overrides,
    renderer: overrides.renderer ?? {
      rendererType: 'GRID',
      rendererConfig: {}
    }
  };
}
