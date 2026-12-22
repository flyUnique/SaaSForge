import { existsSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { describe, expect, it } from 'vitest';

import {
  createPlatformConsoleRouteChildren,
  firstPlatformPath,
  getPlatformConsoleRouteAccess,
  getPlatformRoutePermission,
  platformConsolePages,
  platformMenuItems
} from '@saasforge/platform-console';

const adminWebSrcDir = resolve(dirname(fileURLToPath(import.meta.url)), '../..');

describe('platform console package contract', () => {
  it('exposes reusable menu and permission rules for host web apps', () => {
    expect(platformMenuItems[0]?.path).toBe('/platform/scheduled-tasks');
    expect(firstPlatformPath(new Set(['iam:tenant:read']), new Set(), 'ADMIN')).toBe('/platform/tenants');
    expect(firstPlatformPath(new Set(['iam:tenant:read']), new Set(), 'ORGANIZATION')).toBeUndefined();
    expect(firstPlatformPath(new Set(['async-task:job:read']), new Set(), 'ORGANIZATION')).toBe('/platform/async-jobs');
    expect(getPlatformRoutePermission('/platform/messaging')).toEqual({
      permissions: ['messaging:connection:read', 'messaging:binding:read', 'messaging:subscription:read'],
      mode: 'any'
    });
    expect(getPlatformRoutePermission('/platform/messaging/bindings')).toEqual({
      permissions: ['messaging:binding:read'], mode: 'all'
    });
    expect(getPlatformRoutePermission('/platform/document-templates')).toEqual({
      permissions: ['document:template:read'],
      mode: 'all'
    });
    expect(getPlatformRoutePermission('/platform/todos')).toEqual({
      permissions: ['todo:item:read'],
      mode: 'any'
    });
    expect(getPlatformRoutePermission('/platform/data-retention')).toEqual({
      permissions: ['maintenance:data-retention:read'],
      mode: 'any'
    });
    expect(getPlatformRoutePermission('/platform/bi/charts/1')).toEqual({
      permissions: ['bi:chart:read'],
      mode: 'all'
    });
    expect(getPlatformRoutePermission('/platform/reports/1/designer')).toEqual({
      permissions: ['report:definition:read'],
      mode: 'all'
    });
    expect(getPlatformRoutePermission('/platform/reports/monthly-sales/published-designer')).toEqual({
      permissions: ['report:definition:read'],
      mode: 'all'
    });
    expect(getPlatformRoutePermission('/platform/reports/snapshots/401/viewer')).toEqual({
      permissions: ['report:snapshot:view'],
      mode: 'all'
    });
    expect(getPlatformRoutePermission('/platform/workflow-runs/9201/runtime')).toEqual({
      permissions: ['workflow:run:runtime-read'],
      mode: 'any'
    });
    expect(getPlatformRoutePermission('/platform/ai/invocations')).toEqual({
      permissions: ['ai:invocation:read'],
      mode: 'any'
    });
    expect(getPlatformRoutePermission('/platform/ai/use-cases')).toEqual({
      permissions: ['ai:use-case:read'],
      mode: 'any'
    });
    expect(getPlatformRoutePermission('/platform/agents')).toEqual({
      permissions: [
        'agent:definition:read',
        'agent:run:read',
        'agent:thread:run',
        'agent:approval:read',
        'agent:capability:read',
        'agent:skill:read',
        'agent:mcp:read',
        'agent:policy:read',
        'agent:usage:read'
      ],
      mode: 'any'
    });
    expect(getPlatformRoutePermission('/platform/workflow-templates/agent-onboarding/versions/2/designer')).toEqual({
      permissions: ['workflow:template:edit', 'workflow:template:publish'],
      mode: 'any'
    });
  });

  it('requires definition read for the registered Studio detail route', () => {
    expect(getPlatformRoutePermission('/platform/agents/702/studio')).toEqual({
      permissions: ['agent:definition:read'], mode: 'all'
    });
    expect(getPlatformConsoleRouteAccess('/platform/agents/702/studio')).toMatchObject({
      allowedTenantTypes: ['ADMIN'], requirement: { permissions: ['agent:definition:read'], mode: 'all' }
    });
  });

  it('builds platform route children from package-owned page components and host-supplied guards', () => {
    const routes = createPlatformConsoleRouteChildren({
      guards: {
        RequirePermissionRoute: ({ children }) => <>{children}</>,
        RequireTenantTypeRoute: ({ children }) => <>{children}</>
      }
    });

    expect(routes.map((route) => route.path)).toEqual([
      'platform/credentials',
      'platform/scheduled-tasks',
      'platform/http-endpoint-profiles',
      'platform/messaging',
      'platform/messaging/connections',
      'platform/messaging/bindings',
      'platform/messaging/subscriptions',
      'platform/async-jobs',
      'platform/todos',
      'platform/workflow-runs',
      'platform/workflow-runs/:runId/runtime',
      'platform/ai/invocations',
      'platform/ai/models',
      'platform/ai/use-cases',
      'platform/file-parsing/requests',
      'platform/file-parsing/debug',
      'platform/file-parsing/delivery-subscriptions',
      'platform/file-parsing/tools',
      'platform/file-parsing/profiles',
      'platform/file-parsing/profiles/:profileId',
      'platform/file-parsing/profiles/:profileId/editor',
      'platform/workflow-templates',
      'platform/workflow-templates/:flowCode/versions/:version/designer',
      'platform/managed-function-routes',
      'platform/sandbox-configs',
      'platform/mcp-servers',
      'platform/agents',
      'platform/agents/:definitionId/studio',
      'platform/im/operations',
      'platform/im',
      'platform/im/channels',
      'platform/im/bindings',
      'platform/sandboxes',
      'platform/cache-policies',
      'platform/user-sync',
      'platform/data-retention',
      'platform/compliance',
      'platform/contracts/instances',
      'platform/messages/records',
      'platform/tenants',
      'platform/tenant-app-initialization',
      'platform/permissions',
      'platform/contracts',
      'platform/messages',
      'platform/document-templates',
      'platform/account/security',
      'platform/bi/datasets',
      'platform/bi/datasets/:datasetId',
      'platform/bi/data-exchange',
      'platform/bi/data-exchange/sources/:dataSourceId',
      'platform/bi/data-exchange/queries/:queryId',
      'platform/bi/data-exchange/templates/:templateId',
      'platform/bi/semantics',
      'platform/bi/semantics/dimensions/:dimensionId',
      'platform/bi/semantics/metrics/:metricId',
      'platform/bi/charts',
      'platform/bi/charts/:chartId',
      'platform/bi/dashboards',
      'platform/bi/dashboards/:dashboardId/designer',
      'platform/reports',
      'platform/metadata-releases',
      'platform/metadata-releases/installations/:installationId',
      'platform/reports/:reportId/designer',
      'platform/reports/:reportCode/published-designer',
      'platform/reports/snapshots/:snapshotId/viewer',
      'platform/reports/:reportCode/viewer'
    ]);
    expect(platformConsolePages.FileParsingRequestsPage).toBeTypeOf('function');
    expect(platformConsolePages.FileParsingProfilesPage).toBeTypeOf('function');
    expect(platformConsolePages.FileParsingToolsPage).toBeTypeOf('function');
    expect(platformConsolePages.FileParsingGoldenPage).toBeTypeOf('function');
    expect(routes.find((route) => route.path === 'platform/file-parsing/debug')?.element).toMatchObject({ props: { permissions: ['file-parsing:debug-case:manage', 'file-parsing:debug-run:execute', 'file-parsing:debug-result:read'], mode: 'any' } });
    expect(platformConsolePages.DocumentTemplatesPage).toBeTypeOf('function');
    expect(platformConsolePages.TenantsPage).toBeTypeOf('function');
    expect(platformConsolePages.TenantAppInitializationPage).toBeTypeOf('function');
    expect(platformConsolePages.ReportsPage).toBeTypeOf('function');
    expect(platformConsolePages.WorkflowRunsPage).toBeTypeOf('function');
    expect(platformConsolePages.TodosPage).toBeTypeOf('function');
    expect(platformConsolePages.DataRetentionPage).toBeTypeOf('function');
    expect(platformConsolePages.WorkflowTemplatesPage).toBeTypeOf('function');
    expect(platformConsolePages.AiInvocationsPage).toBeTypeOf('function');
    expect(platformConsolePages.AiUseCasesPage).toBeTypeOf('function');
    expect(platformConsolePages.AgentConsolePage).toBeTypeOf('function');
    expect(platformConsolePages.ImConsolePage).toBeTypeOf('function');
    expect(routes.find((route) => route.path === 'platform/im')?.element).toMatchObject({ props: { permissions: ['im:conversation:read'], mode: 'all' } });
    expect(routes.find((route) => route.path === 'platform/agents')?.element).toMatchObject({
      props: {
        allowedTenantTypes: ['ADMIN']
      }
    });
  });

  it('keeps platform console implementation code out of the admin-web host', () => {
    const legacyPlatformHostPaths = [
      'pages/async-jobs',
      'pages/audit-logs',
      'pages/file-parsing-debug',
      'pages/file-parsing-profiles',
      'pages/file-parsing-requests',
      'pages/bi-charts',
      'pages/bi-dashboard-designer',
      'pages/bi-dashboards',
      'pages/bi-data-exchange',
      'pages/bi-datasets',
      'pages/bi-semantics',
      'pages/document-templates',
      'pages/contracts',
      'pages/external-site-accounts',
      'pages/managed-function-routes',
      'pages/messages',
      'pages/permissions',
      'pages/reports',
      'pages/scheduled-tasks',
      'pages/system-settings',
      'pages/tenants',
      'pages/workflow-run-runtime',
      'pages/workflow-runs',
      'pages/workflow-template-designer',
      'pages/workflow-templates',
      'features/bi/chart-editor',
      'features/bi/dashboard-designer',
      'features/bi/dataset-editor',
      'features/bi/resource-center',
      'features/bi/resource-editor',
      'features/bi/semantic-editor',
      'features/contract',
      'features/document-template',
      'features/external-automation',
      'features/managed-function',
      'features/reporting',
      'features/workflow-designer',
      'entities/async-job',
      'entities/audit',
      'entities/contract',
      'entities/external-automation',
      'entities/file-parsing',
      'entities/managed-function',
      'entities/reporting',
      'entities/scheduled-task',
      'entities/workflow',
      'shared/api/asyncJobApi.ts',
      'shared/api/auditApi.ts',
      'shared/api/companyRegistrationArticlesApi.ts',
      'shared/api/contractApi.ts',
      'shared/api/dataExchangeApi.ts',
      'shared/api/documentTemplateApi.ts',
      'shared/api/externalAutomationApi.ts',
      'shared/api/fileParsingApi.ts',
      'shared/api/managedFunctionApi.ts',
      'shared/api/notificationApi.ts',
      'shared/api/reportingApi.ts',
      'shared/api/scheduledTaskApi.ts',
      'shared/api/systemSettingApi.ts',
      'shared/api/workflowApiParsing.ts',
      'shared/api/workflowRunApi.ts',
      'shared/api/workflowTemplateApi.ts'
    ];

    const remainingHostPaths = legacyPlatformHostPaths
      .filter((path) => existsSync(resolve(adminWebSrcDir, path)));

    expect(remainingHostPaths).toEqual([]);
  });
});

it('renders the exported IM page for an ordinary BUSINESS tenant and applies the real shared permission guard', async () => {
  const { render, screen, cleanup } = await import('@testing-library/react');
  const { MemoryRouter, useRoutes } = await import('react-router-dom');
  const { PlatformConsoleAuthProvider } = await import('@saasforge/platform-console');
  const { replaceAuthSession } = await import('../../shared/api/authSessionStorage');
  const { vi } = await import('vitest');
  replaceAuthSession({ accessToken: 'local-ui-fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  const requested: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    requested.push(url);
    return new Response(JSON.stringify({ success: true, data: url.endsWith('/availability')
      ? { enabled: true, canRead: true, canSend: false, canManageChannels: false, canManageMembers: false, canHandle: false, canManageBindings: false, canDecide: false, canReadFeedback: false, canWriteFeedback: false, canReadDiagnostics: false }
      : [] }), { status: 200 });
  }));
  const tenantContext = { tenantId: '11', tenantCode: 'business-fixture', tenantType: 'ORGANIZATION' as const, tenantName: 'Fixture', tenantVersion: '0' };
  const me = { dataScopes: [], tenant: tenantContext, principal: { principalType: 'SYS_USER' as const, principalId: '22', displayName: 'Reader', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: ['im:conversation:read'], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
  const auth = { me, sessionVersion: 'fixture', availableTenants: [tenantContext], permissionsSet: new Set(me.permissionCodes), rolesSet: new Set<string>(),
    logout: () => {}, isInitializing: false, isSwitchingTenant: false, isAuthenticated: true,
    loadAvailableTenants: async () => [tenantContext], switchTenant: async () => {}, refreshMe: async () => me };
  function Routed() { return useRoutes([...createPlatformConsoleRouteChildren(), { path: '/forbidden', element: <p>Denied by route</p> }]); }
  try {
    render(<PlatformConsoleAuthProvider auth={auth}><MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }} initialEntries={['/platform/im']}><Routed /></MemoryRouter></PlatformConsoleAuthProvider>);
    expect(await screen.findByText('暂无会话', {}, { timeout: 10000 })).toBeTruthy();
    expect(requested.some((url) => /native|users|agents/.test(url))).toBe(false);
    cleanup(); requested.length = 0;
    render(<PlatformConsoleAuthProvider auth={{ ...auth, permissionsSet: new Set() }}><MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }} initialEntries={['/platform/im']}><Routed /></MemoryRouter></PlatformConsoleAuthProvider>);
    expect(await screen.findByText('Denied by route')).toBeTruthy();
    expect(requested).toEqual([]);
  } finally { cleanup(); vi.unstubAllGlobals(); }
});

it('opens the real identity page with only the binding permission and blocks unrelated administration', async () => {
  const { render, screen, cleanup } = await import('@testing-library/react');
  const { MemoryRouter, useRoutes } = await import('react-router-dom');
  const { PlatformConsoleAuthProvider } = await import('@saasforge/platform-console');
  const { replaceAuthSession } = await import('../../shared/api/authSessionStorage');
  const { vi } = await import('vitest');
  replaceAuthSession({ accessToken: 'binding-only-fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const requested: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    requested.push(url); return new Response(JSON.stringify({ success: true, data: url.endsWith('/availability')
      ? { enabled: true, canRead: false, canSend: false, canManageChannels: false, canManageMembers: false, canHandle: false, canManageBindings: true, canDecide: false, canReadFeedback: false, canWriteFeedback: false, canReadDiagnostics: false } : [] }), { status: 200 });
  }));
  const tenantContext = { tenantId: '11', tenantCode: 'binding-fixture', tenantType: 'ORGANIZATION' as const, tenantName: 'Fixture', tenantVersion: '0' };
  const me = { dataScopes: [{ resourceCode: 'im', scopeType: 'ALL', bindingId: null }], tenant: tenantContext, principal: { principalType: 'SYS_USER' as const, principalId: '22', displayName: 'Binder', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: ['im:binding:manage'], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
  const auth = { me, sessionVersion: 'fixture', availableTenants: [tenantContext], permissionsSet: new Set(me.permissionCodes), rolesSet: new Set<string>(),
    logout: () => {}, isInitializing: false, isSwitchingTenant: false, isAuthenticated: true, loadAvailableTenants: async () => [tenantContext], switchTenant: async () => {}, refreshMe: async () => me };
  function Routed() { return useRoutes([...createPlatformConsoleRouteChildren(), { path: '/forbidden', element: <p>Binding route denied</p> }]); }
  try {
    render(<PlatformConsoleAuthProvider auth={auth}><MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }} initialEntries={['/platform/im/bindings']}><Routed /></MemoryRouter></PlatformConsoleAuthProvider>);
    expect(await screen.findByText('暂无我的绑定', {}, { timeout: 10000 })).toBeTruthy();
    expect(requested.some((p) => p.includes('/bindings?') && new URL(p, 'http://localhost').searchParams.get('own') === 'true')).toBe(true);
    expect(requested.some((p) => /conversations|\/users|\/routes|\/channels/.test(p))).toBe(false);
    cleanup(); requested.length = 0;
    render(<PlatformConsoleAuthProvider auth={auth}><MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }} initialEntries={['/platform/im/channels']}><Routed /></MemoryRouter></PlatformConsoleAuthProvider>);
    expect(await screen.findByText('Binding route denied')).toBeTruthy(); expect(requested).toEqual([]);
  } finally { cleanup(); vi.unstubAllGlobals(); }
});

it.each(['/platform/knowledge', '/platform/memories', '/platform/evaluations', '/platform/evaluation-reviews'])('does not mount removed built-in route %s or request its APIs', async (path) => {
  const { render, screen, cleanup } = await import('@testing-library/react');
  const { MemoryRouter, useRoutes } = await import('react-router-dom');
  const { vi } = await import('vitest');
  const fetcher = vi.fn();
  vi.stubGlobal('fetch', fetcher);
  function Routed() { return useRoutes([...createPlatformConsoleRouteChildren(), { path: '*', element: <p>Page unavailable</p> }]); }
  try {
    render(<MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }} initialEntries={[path]}><Routed /></MemoryRouter>);
    expect(screen.getByText('Page unavailable')).toBeInTheDocument();
    expect(fetcher).not.toHaveBeenCalled();
  } finally { cleanup(); vi.unstubAllGlobals(); }
});
