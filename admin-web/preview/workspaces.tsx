import { createFilesDemo } from './mocks/files';
import { PublicRouteBase } from '../../packages/platform-console/src/shared/hooks/usePublicRoute';
import { Suspense } from 'react';
import { createRoot } from 'react-dom/client';
import { createHashRouter, matchRoutes, Navigate, RouterProvider, type RouteObject } from 'react-router-dom';
import zhCN from 'antd/locale/zh_CN';
import 'dayjs/locale/zh-cn';

import { PlatformConsoleAuthProvider } from '../../packages/platform-console/src/features/auth/AuthProvider';
import { configureAuthSessionStorage } from '../../packages/platform-console/src/shared/api/authSessionStorage';
import { DesignProvider } from '../../packages/platform-console/src/shared/design/DesignProvider';
import { DraftNavigationProvider } from '../../packages/platform-console/src/shared/hooks/useDraftNavigationGuard';
import type { PlatformConsoleAuthState } from '../../packages/platform-console/src/types';
import { createPlatformConsoleRouteChildren } from '../../packages/platform-console/src/routes';
import { createCredentialsDemo } from './mocks/credentials';
import { createBiDemo } from './mocks/bi';
import { createReportsDemo } from './mocks/reports';
import { createOperationsDemo } from './mocks/operations';
import { installMockTransport } from './mocks/runtime';

// Only UI components are shared. No production bootstrap, session or network fallback.
configureAuthSessionStorage({ namespace: 'saasforge.prototype' });
function createSession() {
  const bi = createBiDemo();
  const files = createFilesDemo();
  const reports = createReportsDemo(bi.reportDatasets, files);
  return {
    handlers: [createOperationsDemo(), createCredentialsDemo(), files.handle, reports.handle, bi.handle],
    close() {
      reports.close();
      files.close();
      bi.close();
    }
  };
}
let session = createSession();
installMockTransport((request) => {
  for (const handle of session.handlers) {
    const result = handle(request);
    if (result !== undefined) return result;
  }
});

const supported = [
  'platform/reports',
  'platform/async-jobs',
  'platform/todos',
  'platform/http-endpoint-profiles',
  'platform/mcp-servers',
  'platform/bi/datasets',
  'platform/bi/semantics',
  'platform/bi/charts',
  'platform/bi/dashboards'
];
const routes: RouteObject[] = [
  { path: '/', element: <Navigate to="/dashboard" replace /> },
  ...createPlatformConsoleRouteChildren().filter(({ path }) =>
    supported.some((root) => path === root || path?.startsWith(root + '/'))
  ),
  {
    path: '/dashboard',
    lazy: async () => {
      const { Home, loadHome } = await import('./Dashboards');
      return { Component: Home, loader: loadHome };
    }
  },
  { path: '/dashboard/:dashboardCode', lazy: async () => ({ Component: (await import('./Dashboards')).Viewer }) },
  {
    path: '/share/reports/:token',
    lazy: async () => ({
      Component: (await import('../../packages/platform-console/src/features/reporting/sharing/PublicReportSharePage'))
        .PublicReportSharePage
    })
  },
  {
    path: '/share/bi/dashboard/:shareToken',
    lazy: async () => ({ Component: (await import('./Dashboards')).SharedViewer })
  }
];

function demoAuth(tenantName: string, logout: () => void): PlatformConsoleAuthState {
  const tenant = { tenantId: '101', tenantCode: 'demo', tenantType: 'ADMIN' as const, tenantName, tenantVersion: '1' };
  const me = {
    tenant,
    app: { appId: '10', appCode: 'demo', appName: '管理后台', appVersion: '1' },
    principal: {
      principalType: 'SYS_USER' as const,
      principalId: '1001',
      displayName: '常飞',
      userType: 'INTERNAL' as const
    },
    roleCodes: ['SUPER_ADMIN'],
    permissionCodes: [],
    dataScopes: [],
    primaryOrgId: null,
    orgIds: [],
    positionIds: [],
    authMethod: 'BEARER' as const,
    traceId: null
  };
  return {
    me,
    sessionVersion: 'prototype',
    isAuthenticated: true,
    isInitializing: false,
    isSwitchingTenant: false,
    rolesSet: new Set(me.roleCodes),
    permissionsSet: new Set<string>(),
    availableTenants: [tenant],
    loadAvailableTenants: async () => [tenant],
    switchTenant: async () => {},
    refreshMe: async () => me,
    logout
  };
}

// Keep the mounted editor alive when the shell opens search or an account menu.
// Route all navigation through the same history so the editor's dirty guard runs.
export function createWorkspaces(tenant: string, change: (path: string) => void, logout: () => void) {
  const host = document.createElement('div');
  host.className = 'prototype-workspace';
  const root = createRoot(host);
  const router = createHashRouter([...routes, { path: '*', element: null }]);
  // Plain links in the console (including portalled modals) target BrowserRouter
  // paths in production. Keep them in this tab's in-memory session and history.
  function followConsoleLink(event: MouseEvent) {
    if (event.defaultPrevented || !(event.target instanceof Element)) return;
    const link = event.target.closest<HTMLAnchorElement>('a[href]');
    if (!link || link.hasAttribute('download') || link.origin !== location.origin) return;
    if (!/^\/(platform|dashboard|account|rbac)(\/|$)/.test(link.pathname)) return;
    event.preventDefault();
    void router.navigate(link.pathname + link.search + link.hash);
  }
  document.addEventListener('click', followConsoleLink);
  document.addEventListener('auxclick', followConsoleLink);
  const auth = demoAuth(tenant, logout);
  let previous = router.state.location;
  const unsubscribe = router.subscribe(({ location }) => {
    if (location === previous) return;
    previous = location;
    if (location.pathname === '/login') logout();
    else change(location.pathname === '/' ? '/dashboard' : location.pathname + location.search);
  });
  root.render(
    <DesignProvider locale={zhCN}>
      <DraftNavigationProvider>
        <PlatformConsoleAuthProvider auth={auth}>
          <Suspense fallback={<div role="status">正在加载…</div>}>
            <PublicRouteBase.Provider value={location.pathname + '#'}>
              <RouterProvider router={router} future={{ v7_startTransition: true }} />
            </PublicRouteBase.Provider>
          </Suspense>
        </PlatformConsoleAuthProvider>
      </DraftNavigationProvider>
    </DesignProvider>
  );
  return {
    host,
    handles: (path: string) => Boolean(matchRoutes(routes, path)),
    navigate: (path: string, replace = false) => router.navigate(path, { replace }),
    close() {
      document.removeEventListener('click', followConsoleLink);
      document.removeEventListener('auxclick', followConsoleLink);
      unsubscribe();
      router.dispose();
      root.unmount();
      session.close();
      session = createSession();
    }
  };
}
