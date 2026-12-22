import type { ComponentType, ReactNode } from 'react';
import { matchRoutes } from 'react-router-dom';
import type { RouteObject } from 'react-router-dom';

import {
  RequirePermissionRoute as DefaultRequirePermissionRoute
} from './features/permissions/RequirePermissionRoute';
import {
  RequireTenantTypeRoute as DefaultRequireTenantTypeRoute
} from './features/permissions/RequireTenantTypeRoute';
import { getPlatformRoutePermission } from './routePermissions';
import type { PermissionMode, PermissionRequirement, PlatformTenantType } from './types';
import { platformConsolePages } from './pages';

export type PlatformPermissionRouteProps = {
  permissions?: string[];
  mode?: PermissionMode;
  children: ReactNode;
};

export type PlatformTenantTypeRouteProps = {
  allowedTenantTypes: PlatformTenantType[];
  children: ReactNode;
};

export type PlatformConsoleRouteGuards = {
  RequirePermissionRoute: ComponentType<PlatformPermissionRouteProps>;
  RequireTenantTypeRoute: ComponentType<PlatformTenantTypeRouteProps>;
};

type PlatformRouteAccess = {
  permissionPath: string;
  requirement?: PermissionRequirement;
  allowedTenantTypes?: PlatformTenantType[];
};

type PageComponent = ComponentType & { preload?: () => void };

export type PlatformConsolePageRegistry = {
  IdentitySyncPage: PageComponent;
  DataRetentionPage: PageComponent;
  TodosPage: PageComponent;
  ScheduledTasksPage: PageComponent;
  HttpProfilesPage: PageComponent;
  MessagingWorkspacePage: PageComponent;
  CredentialsPage: PageComponent;
  AsyncJobsPage: PageComponent;
  AiInvocationsPage: PageComponent;
  AiUseCasesPage: PageComponent;
  AiModelsPage: PageComponent;
  AgentConsolePage: PageComponent;
  McpServersPage: PageComponent;
  AgentStudioPage: PageComponent;
  ImOperationsPage: PageComponent;
  ImConsolePage: PageComponent;
  ImChannelsPage: PageComponent;
  ImBindingsPage: PageComponent;
  SandboxConfigsPage: PageComponent;
  SandboxesPage: PageComponent;
  FileParsingRequestsPage: PageComponent;
  FileParsingProfilesPage: PageComponent;
  FileParseDeliverySubscriptionsPage: PageComponent;
  FileParseProfileDetailPage: PageComponent;
  FileParseProfileEditorPage: PageComponent;
  FileParsingToolsPage: PageComponent;
  FileParsingGoldenPage: PageComponent;
  ManagedFunctionRoutesPage: PageComponent;
  MetadataReleasesPage: PageComponent;
  MetadataReleaseDetailPage: PageComponent;
  WorkflowRunsPage: PageComponent;
  WorkflowRunRuntimePage: PageComponent;
  WorkflowTemplatesPage: PageComponent;
  WorkflowTemplateDesignerPage: PageComponent;
  AuditLogsPage: PageComponent;
  CachePoliciesPage: PageComponent;
  TenantsPage: PageComponent;
  TenantAppInitializationPage: PageComponent;
  PermissionsPage: PageComponent;
  ContractsPage: PageComponent;
  ContractInstancesPage: PageComponent;
  MessagesPage: PageComponent;
  MessageRecordsPage: PageComponent;
  DocumentTemplatesPage: PageComponent;
  AccountSecurityPage: PageComponent;
  BiDatasetsPage: PageComponent;
  BiDatasetEditorPage: PageComponent;
  BiDataExchangePage: PageComponent;
  ExchangeDataSourceWorkspacePage: PageComponent;
  ExchangeQueryWorkspacePage: PageComponent;
  ExchangeTemplateWorkspacePage: PageComponent;
  BiSemanticsPage: PageComponent;
  BiDimensionEditorPage: PageComponent;
  BiMetricEditorPage: PageComponent;
  BiChartsPage: PageComponent;
  BiChartEditorPage: PageComponent;
  BiDashboardsPage: PageComponent;
  BiDashboardDesignerPage: PageComponent;
  ReportsPage: PageComponent;
  ReportDesignerPage: PageComponent;
  ReportViewerPage: PageComponent;
};

export type CreatePlatformConsoleRoutesOptions = {
  pages?: PlatformConsolePageRegistry;
  guards?: PlatformConsoleRouteGuards;
};

export function createPlatformConsoleRouteChildren({
  pages = platformConsolePages,
  guards = defaultPlatformConsoleRouteGuards
}: CreatePlatformConsoleRoutesOptions = {}): RouteObject[] {
  const AccountSecurityPage = pages.AccountSecurityPage;

  return [
    platformPermissionRoute('platform/credentials', '/platform/credentials', pages.CredentialsPage, guards),
    platformPermissionRoute('platform/scheduled-tasks', '/platform/scheduled-tasks', pages.ScheduledTasksPage, guards),
    platformPermissionRoute('platform/http-endpoint-profiles', '/platform/http-endpoint-profiles', pages.HttpProfilesPage, guards),
    platformAdminRoute('platform/messaging', '/platform/messaging', pages.MessagingWorkspacePage, guards),
    platformAdminRoute('platform/messaging/connections', '/platform/messaging/connections', pages.MessagingWorkspacePage, guards),
    platformAdminRoute('platform/messaging/bindings', '/platform/messaging/bindings', pages.MessagingWorkspacePage, guards),
    platformAdminRoute('platform/messaging/subscriptions', '/platform/messaging/subscriptions', pages.MessagingWorkspacePage, guards),
    platformPermissionRoute('platform/async-jobs', '/platform/async-jobs', pages.AsyncJobsPage, guards),
    platformPermissionRoute('platform/todos', '/platform/todos', pages.TodosPage, guards),
    platformPermissionRoute('platform/workflow-runs', '/platform/workflow-runs', pages.WorkflowRunsPage, guards),
    platformPermissionRoute(
      'platform/workflow-runs/:runId/runtime',
      '/platform/workflow-runs/1/runtime',
      pages.WorkflowRunRuntimePage,
      guards
    ),
    platformPermissionRoute(
      'platform/ai/invocations',
      '/platform/ai/invocations',
      pages.AiInvocationsPage,
      guards
    ),
    platformPermissionRoute('platform/ai/models', '/platform/ai/models', pages.AiModelsPage, guards),
    platformPermissionRoute(
      'platform/ai/use-cases',
      '/platform/ai/use-cases',
      pages.AiUseCasesPage,
      guards
    ),
    platformPermissionRoute(
      'platform/file-parsing/requests',
      '/platform/file-parsing/requests',
      pages.FileParsingRequestsPage,
      guards
    ),
    platformPermissionRoute('platform/file-parsing/debug', '/platform/file-parsing/debug', pages.FileParsingGoldenPage, guards),
    platformPermissionRoute('platform/file-parsing/delivery-subscriptions', '/platform/file-parsing/delivery-subscriptions',
      pages.FileParseDeliverySubscriptionsPage, guards),
    platformPermissionRoute('platform/file-parsing/tools', '/platform/file-parsing/tools', pages.FileParsingToolsPage, guards),
    platformPermissionRoute(
      'platform/file-parsing/profiles',
      '/platform/file-parsing/profiles',
      pages.FileParsingProfilesPage,
      guards
    ),
    platformPermissionRoute('platform/file-parsing/profiles/:profileId', '/platform/file-parsing/profiles/1', pages.FileParseProfileDetailPage, guards),
    platformPermissionRoute('platform/file-parsing/profiles/:profileId/editor', '/platform/file-parsing/profiles/1/editor', pages.FileParseProfileEditorPage, guards),
    platformAdminRoute(
      'platform/workflow-templates',
      '/platform/workflow-templates',
      pages.WorkflowTemplatesPage,
      guards
    ),
    platformAdminRoute(
      'platform/workflow-templates/:flowCode/versions/:version/designer',
      '/platform/workflow-templates/agent-onboarding/versions/1/designer',
      pages.WorkflowTemplateDesignerPage,
      guards
    ),
    platformPermissionRoute(
      'platform/managed-function-routes',
      '/platform/managed-function-routes',
      pages.ManagedFunctionRoutesPage,
      guards
    ),
    platformPermissionRoute(
      'platform/sandbox-configs',
      '/platform/sandbox-configs',
      pages.SandboxConfigsPage,
      guards
    ),
    platformPermissionRoute('platform/mcp-servers', '/platform/mcp-servers', pages.McpServersPage, guards),
    platformAdminRoute('platform/agents', '/platform/agents', pages.AgentConsolePage, guards),
    platformAdminRoute(
      'platform/agents/:definitionId/studio',
      '/platform/agents/1/studio',
      pages.AgentStudioPage,
      guards
    ),
    platformPermissionRoute('platform/im/operations', '/platform/im/operations', pages.ImOperationsPage, guards),
    platformPermissionRoute('platform/im', '/platform/im', pages.ImConsolePage, guards),
    platformPermissionRoute('platform/im/channels', '/platform/im/channels', pages.ImChannelsPage, guards),
    platformPermissionRoute('platform/im/bindings', '/platform/im/bindings', pages.ImBindingsPage, guards),
    platformPermissionRoute('platform/sandboxes', '/platform/sandboxes', pages.SandboxesPage, guards),
    platformPermissionRoute('platform/cache-policies', '/platform/cache-policies', pages.CachePoliciesPage, guards),
    platformAdminRoute('platform/user-sync', '/platform/user-sync', pages.IdentitySyncPage, guards),
    platformAdminRoute('platform/data-retention', '/platform/data-retention', pages.DataRetentionPage, guards),
    platformPermissionRoute('platform/compliance', '/platform/compliance', pages.AuditLogsPage, guards),
    platformPermissionRoute(
      'platform/contracts/instances',
      '/platform/contracts/instances',
      pages.ContractInstancesPage,
      guards
    ),
    platformPermissionRoute(
      'platform/messages/records',
      '/platform/messages/records',
      pages.MessageRecordsPage,
      guards
    ),
    platformAdminRoute('platform/tenants', '/platform/tenants', pages.TenantsPage, guards),
    platformAdminRoute(
      'platform/tenant-app-initialization',
      '/platform/tenant-app-initialization',
      pages.TenantAppInitializationPage,
      guards
    ),
    platformPermissionRoute('platform/permissions', '/platform/permissions', pages.PermissionsPage, guards),
    platformAdminRoute('platform/contracts', '/platform/contracts', pages.ContractsPage, guards),
    platformAdminRoute('platform/messages', '/platform/messages', pages.MessagesPage, guards),
    platformPermissionRoute(
      'platform/document-templates',
      '/platform/document-templates',
      pages.DocumentTemplatesPage,
      guards
    ),
    {
      path: 'platform/account/security',
      handle: { preload: AccountSecurityPage.preload, access: { permissionPath: '/platform/account/security' } satisfies PlatformRouteAccess },
      element: <AccountSecurityPage />
    },
    platformAdminRoute('platform/bi/datasets', '/platform/bi/datasets', pages.BiDatasetsPage, guards),
    platformAdminRoute('platform/bi/datasets/:datasetId', '/platform/bi/datasets/1', pages.BiDatasetEditorPage, guards),
    platformAdminRoute('platform/bi/data-exchange', '/platform/bi/data-exchange', pages.BiDataExchangePage, guards),
    platformAdminRoute('platform/bi/data-exchange/sources/:dataSourceId', '/platform/bi/data-exchange/sources/1', pages.ExchangeDataSourceWorkspacePage, guards),
    platformAdminRoute('platform/bi/data-exchange/queries/:queryId', '/platform/bi/data-exchange/queries/1', pages.ExchangeQueryWorkspacePage, guards),
    platformAdminRoute('platform/bi/data-exchange/templates/:templateId', '/platform/bi/data-exchange/templates/1', pages.ExchangeTemplateWorkspacePage, guards),
    platformAdminRoute('platform/bi/semantics', '/platform/bi/semantics', pages.BiSemanticsPage, guards),
    platformAdminRoute(
      'platform/bi/semantics/dimensions/:dimensionId',
      '/platform/bi/semantics/dimensions/1',
      pages.BiDimensionEditorPage,
      guards
    ),
    platformAdminRoute(
      'platform/bi/semantics/metrics/:metricId',
      '/platform/bi/semantics/metrics/1',
      pages.BiMetricEditorPage,
      guards
    ),
    platformAdminRoute('platform/bi/charts', '/platform/bi/charts', pages.BiChartsPage, guards),
    platformAdminRoute('platform/bi/charts/:chartId', '/platform/bi/charts/1', pages.BiChartEditorPage, guards),
    platformAdminRoute('platform/bi/dashboards', '/platform/bi/dashboards', pages.BiDashboardsPage, guards),
    platformAdminRoute(
      'platform/bi/dashboards/:dashboardId/designer',
      '/platform/bi/dashboards/1/designer',
      pages.BiDashboardDesignerPage,
      guards
    ),
    platformAdminRoute('platform/reports', '/platform/reports', pages.ReportsPage, guards),
    platformAdminRoute(
      'platform/metadata-releases',
      '/platform/metadata-releases',
      pages.MetadataReleasesPage,
      guards
    ),
    platformAdminRoute(
      'platform/metadata-releases/installations/:installationId',
      '/platform/metadata-releases/installations/1',
      pages.MetadataReleaseDetailPage,
      guards
    ),
    platformAdminRoute(
      'platform/reports/:reportId/designer',
      '/platform/reports/1/designer',
      pages.ReportDesignerPage,
      guards
    ),
    platformAdminRoute(
      'platform/reports/:reportCode/published-designer',
      '/platform/reports/report-code/published-designer',
      pages.ReportDesignerPage,
      guards
    ),
    platformAdminRoute(
      'platform/reports/snapshots/:snapshotId/viewer',
      '/platform/reports/snapshots/1/viewer',
      pages.ReportViewerPage,
      guards
    ),
    platformAdminRoute(
      'platform/reports/:reportCode/viewer',
      '/platform/reports/report-code/viewer',
      pages.ReportViewerPage,
      guards
    )
  ];
}

const defaultPlatformConsoleRouteGuards: PlatformConsoleRouteGuards = {
  RequirePermissionRoute: DefaultRequirePermissionRoute,
  RequireTenantTypeRoute: DefaultRequireTenantTypeRoute
};

const defaultPlatformRoutes = createPlatformConsoleRouteChildren();

export function getPlatformConsoleRouteAccess(pathname: string): PlatformRouteAccess | undefined {
  return matchRoutes(defaultPlatformRoutes, { pathname })?.[0].route.handle?.access;
}

function platformPermissionRoute(
  routePath: string,
  permissionPath: string,
  Page: PageComponent,
  guards: PlatformConsoleRouteGuards,
  allowedTenantTypes?: PlatformTenantType[]
): RouteObject {
  const { RequirePermissionRoute, RequireTenantTypeRoute } = guards;
  const requirement = getPlatformRoutePermission(permissionPath);
  const content = <RequirePermissionRoute {...requirement}><Page /></RequirePermissionRoute>;
  return {
    path: routePath,
    handle: { preload: Page.preload, access: { permissionPath, requirement, allowedTenantTypes } satisfies PlatformRouteAccess },
    element: allowedTenantTypes
      ? <RequireTenantTypeRoute allowedTenantTypes={allowedTenantTypes}>{content}</RequireTenantTypeRoute>
      : content
  };
}

function platformAdminRoute(
  routePath: string,
  permissionPath: string,
  Page: PageComponent,
  guards: PlatformConsoleRouteGuards
): RouteObject {
  return platformPermissionRoute(routePath, permissionPath, Page, guards, ['ADMIN']);
}
