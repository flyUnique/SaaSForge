vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: 'fixture-session', me: { app: { appId: '10' }, tenant: { tenantId: '101' }, principal: { principalId: '1001' } } }) }));
import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter, Route, Routes } from 'react-router-dom';

import { DashboardViewerPage } from './DashboardViewerPage';

const viewerMock = vi.hoisted(() => ({
  DashboardViewer: vi.fn(({ dashboardCode, enableShare }: { dashboardCode: string; enableShare?: boolean }) => (
    <div>viewer:{dashboardCode}:{String(enableShare)}</div>
  ))
}));

vi.mock('@saasforge/platform-console', () => viewerMock);

describe('DashboardViewerPage', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('passes the route dashboard code into the published Viewer', () => {
    render(
      <MemoryRouter initialEntries={['/dashboard/SALES']}>
        <Routes>
          <Route path="/dashboard/:dashboardCode" element={<DashboardViewerPage />} />
        </Routes>
      </MemoryRouter>
    );

    expect(screen.getByText('viewer:SALES:true')).toBeInTheDocument();
    expect(viewerMock.DashboardViewer.mock.calls[0]?.[0]).toMatchObject({ shareCacheScope: JSON.stringify(['fixture-session', '10', '101', '1001']) });
  });
});
