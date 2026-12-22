import { createBrowserRouter, Navigate } from 'react-router-dom';
import {
  lazyPage,
  preloadRoutePage,
  createPlatformConsoleRouteChildren,
  PublicReportSharePage,
  SpreadsheetCanvasCompatibilityPage
} from '@saasforge/platform-console';

import { App } from '../App';
import { useAuth } from '../../features/auth/AuthProvider';
import { resolvePostLoginPath } from '../../features/auth/tenantSwitchLanding';
import { AdminLayout } from '../../layouts/AdminLayout/AdminLayout';
import { PlatformLayout } from '../../layouts/PlatformLayout/PlatformLayout';
import { ForbiddenPage } from '../../pages/forbidden/ForbiddenPage';
import { LoginPage } from '../../pages/login/LoginPage';
import { ExternalCallbackPage } from '../../pages/login/ExternalCallbackPage';
import { externalLoginCallbackLoader } from '../../features/auth/externalCallbackLoader';
import { NotFoundPage } from '../../pages/not-found/NotFoundPage';
import { RequireTenantTypeRoute } from '../../features/permissions/RequireTenantTypeRoute';
import { RequireAuthRoute } from '../../features/permissions/RequireAuthRoute';
import { RequireConsoleRoute } from '../../features/permissions/RequireConsoleRoute';
import { RequirePermissionRoute } from '../../features/permissions/RequirePermissionRoute';
import { getRoutePermission } from './routePermissions';

const DashboardPage = lazyPage<object>(() => import('../../pages/dashboard/DashboardPage').then(module => ({ default: module.DashboardPage })));
const DashboardShareViewerPage = lazyPage<object>(() => import('../../pages/dashboard/DashboardShareViewerPage').then(module => ({ default: module.DashboardShareViewerPage })));
const DashboardViewerPage = lazyPage<object>(() => import('../../pages/dashboard/DashboardViewerPage').then(module => ({ default: module.DashboardViewerPage })));
const RbacPage = lazyPage<{ area?: 'BUSINESS' | 'PLATFORM_CONFIG' }>(() => import('../../pages/rbac/RbacPage').then(module => ({ default: module.RbacPage })));
const AccountSecurityPage = lazyPage<object>(() => import('../../pages/account-security/AccountSecurityPage').then(module => ({ default: module.AccountSecurityPage })));

function preloadPage(path: string) {
  preloadRoutePage(router.routes, path);
}

function ConsoleHomeRedirect() {
  const { me } = useAuth();
  return <Navigate to={resolvePostLoginPath(me)} replace />;
}

const e2eRoutes = import.meta.env.MODE === 'e2e'
  ? [{
    path: 'platform/reports/test-canvas',
    element: (
      <SpreadsheetCanvasCompatibilityPage />
    )
  }]
  : [];

export const router = createBrowserRouter([
  {
    path: '/',
    element: <App />,
    children: [
      {
        index: true,
        element: <RequireAuthRoute><ConsoleHomeRedirect /></RequireAuthRoute>
      },
      {
        path: 'login',
        element: <LoginPage />
      },
      { path: 'login/external/:provider/callback', element: <ExternalCallbackPage />, loader: externalLoginCallbackLoader },
      {
        path: 'forbidden',
        element: <ForbiddenPage />
      },
      {
        path: 'share/bi/dashboard/:shareToken',
        element: <DashboardShareViewerPage />
      },
      {
        path: 'share/reports/:token',
        element: <PublicReportSharePage />
      },
      ...e2eRoutes,
      {
        element: (
          <RequireAuthRoute>
            <RequireConsoleRoute><AdminLayout preloadPage={preloadPage} /></RequireConsoleRoute>
          </RequireAuthRoute>
        ),
        children: [
          {
            path: 'dashboard',
            handle: { preload: DashboardPage.preload },
            element: (
              <RequirePermissionRoute {...getRoutePermission('/dashboard')}>
                <DashboardPage />
              </RequirePermissionRoute>
            )
          },
          {
            path: 'dashboard/:dashboardCode',
            handle: { preload: DashboardViewerPage.preload },
            element: (
              <RequirePermissionRoute {...getRoutePermission('/dashboard/:dashboardCode')}>
                <DashboardViewerPage />
              </RequirePermissionRoute>
            )
          },
          {
            path: 'account/security',
            handle: { preload: AccountSecurityPage.preload },
            element: (
              <RequireAuthRoute>
                <AccountSecurityPage />
              </RequireAuthRoute>
            )
          },
          {
            path: 'rbac',
            handle: { preload: RbacPage.preload },
            element: (
              <RequirePermissionRoute {...getRoutePermission('/rbac')}>
                <RbacPage />
              </RequirePermissionRoute>
            )
          }
        ]
      },
      {
        element: (
          <RequireAuthRoute>
            <PlatformLayout preloadPage={preloadPage} />
          </RequireAuthRoute>
        ),
        children: [...createPlatformConsoleRouteChildren(), {
          path: 'platform/rbac',
          handle: { preload: RbacPage.preload },
          element: <RequireTenantTypeRoute allowedTenantTypes={['ADMIN']}>
            <RequirePermissionRoute {...getRoutePermission('/platform/rbac')}>
              <RbacPage area="PLATFORM_CONFIG" />
            </RequirePermissionRoute>
          </RequireTenantTypeRoute>
        }]
      },
      {
        path: '*',
        element: <NotFoundPage />
      }
    ]
  }
]);
