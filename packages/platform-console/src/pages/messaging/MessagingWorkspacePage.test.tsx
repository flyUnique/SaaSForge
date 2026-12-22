import { fireEvent, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import { listMessaging } from '../../shared/api/messagingApi';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import type { PlatformConsoleAuthState, PlatformTenantType } from '../../types';
import { MessagingWorkspacePage } from './MessagingWorkspacePage';

vi.mock('../../shared/api/messagingApi', async () => ({
  ...await vi.importActual<typeof import('../../shared/api/messagingApi')>('../../shared/api/messagingApi'),
  listMessaging: vi.fn()
}));

function HistoryControls() {
  const { pathname } = useLocation();
  const navigate = useNavigate();
  return <><output aria-label="当前路径">{pathname}</output><button onClick={() => navigate(-1)}>上一个页面</button></>;
}

function open(path: string, permissions: string[], tenantType: PlatformTenantType = 'ADMIN') {
  const auth: PlatformConsoleAuthState = {
    me: { tenant: { tenantId: '2', tenantCode: 'fixture', tenantName: 'Fixture', tenantType, tenantVersion: '0' } } as PlatformConsoleAuthState['me'],
    sessionVersion: 'session', permissionsSet: new Set(permissions), rolesSet: new Set(),
    isAuthenticated: true, isInitializing: false, isSwitchingTenant: false, availableTenants: [],
    logout: vi.fn(), loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null
  };
  return renderWithDesign(<MemoryRouter initialEntries={[path]}>
    <PlatformConsoleAuthProvider auth={auth}>
      <HistoryControls />
      <Routes>
        <Route path="/platform/messaging/*" element={<MessagingWorkspacePage />} />
        <Route path="/forbidden" element={<div>禁止访问</div>} />
      </Routes>
    </PlatformConsoleAuthProvider>
  </MemoryRouter>);
}

describe('message queue workspace', () => {
  beforeEach(() => {
    vi.mocked(listMessaging).mockReset().mockResolvedValue({
      items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
    });
  });

  it('opens the first authorized tab from the menu without loading other resources', async () => {
    open('/platform/messaging', ['messaging:binding:read']);
    expect(screen.getByRole('tab', { name: '发送目标', selected: true })).toBeVisible();
    expect(screen.getAllByRole('tab')).toHaveLength(1);
    await waitFor(() => expect(listMessaging).toHaveBeenCalledWith('bindings', 'APP', expect.anything()));
    expect(listMessaging).toHaveBeenCalledOnce();
  });

  it('opens a bookmarked tab, keeps the resource URL on switch, and restores the tab on back', async () => {
    open('/platform/messaging/subscriptions', ['messaging:connection:read', 'messaging:subscription:read']);
    expect(screen.getByRole('tab', { name: '消费订阅', selected: true })).toBeVisible();
    await waitFor(() => expect(listMessaging).toHaveBeenCalledWith('subscriptions', 'APP', expect.anything()));
    expect(listMessaging).toHaveBeenCalledOnce();
    fireEvent.click(screen.getByRole('tab', { name: '消息集群' }));
    expect(screen.getByLabelText('当前路径')).toHaveTextContent('/platform/messaging/connections');
    expect(screen.getByRole('tab', { name: '消息集群', selected: true })).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: '上一个页面' }));
    expect(screen.getByRole('tab', { name: '消费订阅', selected: true })).toBeVisible();
  });

  it.each([
    ['ADMIN', 'messaging:binding:read'],
    ['ORGANIZATION', 'messaging:connection:read']
  ] as const)('blocks unauthorized deep links for %s before fetching any resource', async (tenant, permission) => {
    open('/platform/messaging/connections', [permission], tenant);
    expect(await screen.findByText('禁止访问')).toBeVisible();
    expect(listMessaging).not.toHaveBeenCalled();
  });
});
