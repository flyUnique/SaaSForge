import { cleanup, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { RequireAuthRoute } from './RequireAuthRoute';

const authMock = vi.hoisted(() => ({
  isAuthenticated: true,
  isInitializing: false,
  isSwitchingTenant: false
}));

vi.mock('../auth/AuthProvider', () => ({
  useAuth: () => ({
    isAuthenticated: authMock.isAuthenticated,
    isInitializing: authMock.isInitializing,
    isSwitchingTenant: authMock.isSwitchingTenant
  })
}));

describe('RequireAuthRoute', () => {
  beforeEach(() => {
    authMock.isAuthenticated = true;
    authMock.isInitializing = false;
    authMock.isSwitchingTenant = false;
  });

  afterEach(() => {
    cleanup();
  });

  it('keeps the current page while a tenant switch is in progress', () => {
    authMock.isAuthenticated = false;
    authMock.isSwitchingTenant = true;

    renderRoute();

    expect(screen.queryByText('login page')).not.toBeInTheDocument();
    expect(screen.queryByText('protected content')).not.toBeInTheDocument();
  });

  it('sends unauthenticated users to login after initialization', () => {
    authMock.isAuthenticated = false;

    renderRoute();

    expect(screen.getByText('login page')).toBeInTheDocument();
    expect(screen.getByLabelText('返回地址')).toHaveTextContent('/app?tab=history#events');
    expect(screen.queryByText('protected content')).not.toBeInTheDocument();
  });
});

function renderRoute() {
  render(
    <MemoryRouter initialEntries={['/app?tab=history#events']}>
      <Routes>
        <Route
          path="/app"
          element={(
            <RequireAuthRoute>
              <div>protected content</div>
            </RequireAuthRoute>
          )}
        />
        <Route path="/login" element={<LoginProbe />} />
      </Routes>
    </MemoryRouter>
  );
}

function LoginProbe() {
  const location = useLocation();
  return <><div>login page</div><output aria-label="返回地址">{location.state?.from}</output></>;
}
