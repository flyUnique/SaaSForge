import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter, Route, Routes } from 'react-router-dom';

import { DashboardShareViewerPage } from './DashboardShareViewerPage';

const viewerMock = vi.hoisted(() => ({
  useDocumentTitle: vi.fn(),
  useRecoveryFocus: vi.fn(),
  DashboardViewer: vi.fn(({
    dashboardCode,
    api,
    enableShare
  }: {
    dashboardCode: string;
    api?: {
      loadDefinition: (dashboardCode: string) => unknown;
      queryDashboard: (dashboardCode: string, request: unknown) => unknown;
    };
    enableShare?: boolean;
  }) => (
    <div>
      shared-viewer:{dashboardCode}:{String(Boolean(api))}:{String(enableShare)}
    </div>
  ))
}));

const biApiMock = vi.hoisted(() => ({
  getSharedDashboard: vi.fn(),
  querySharedDashboard: vi.fn()
}));

vi.mock('@saasforge/platform-console', () => ({ ...viewerMock, ...biApiMock }));

describe('DashboardShareViewerPage', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('renders a public viewer backed by share-link APIs without enabling re-share', () => {
    render(
      <MemoryRouter initialEntries={['/share/bi/dashboard/token-123']}>
        <Routes>
          <Route path="/share/bi/dashboard/:shareToken" element={<DashboardShareViewerPage />} />
        </Routes>
      </MemoryRouter>
    );

    expect(viewerMock.useDocumentTitle).toHaveBeenCalledWith('共享看板');
    expect(screen.getByText('shared-viewer:token-123:true:undefined')).toBeInTheDocument();

    const props = viewerMock.DashboardViewer.mock.calls[0][0];
    expect(props.api).toBeDefined();
    props.api?.loadDefinition('ignored-code');
    props.api?.queryDashboard('ignored-code', { expectedRevision: 1, filters: {}, forceRefresh: true });

    expect(biApiMock.getSharedDashboard).toHaveBeenCalledWith('token-123');
    expect(biApiMock.querySharedDashboard).toHaveBeenCalledWith('token-123', { filters: {}, forceRefresh: true });
  });
});
