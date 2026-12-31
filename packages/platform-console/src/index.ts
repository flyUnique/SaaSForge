import { lazyPage } from './shared/design/lazyPage';
export {
  canOpenPlatformConfig,
  canOpenPlatformConsole,
  canOpenRuntimeCenter,
  firstPlatformConfigPath,
  firstPlatformPath,
  firstRuntimeCenterPath,
  getPlatformMenuItemByPath,
  getPlatformMenuPermission,
  platformMenuItems
} from './menu';
export {
  filterPlatformMenuItemsByPermissions,
  hasPlatformPermission,
  hasPlatformPermissionCode,
  platformMenuPermissionRequirement,
  platformTenantTypeAllowed,
  toResourceWildcardPermission
} from './permissions';
export { groupPermissionCodes, hasPermissionUnderPrefix } from './features/permissions/permissionUtils';
export { createPermissionGate } from './features/permissions/createPermissionGate';
export {
  getPlatformRoutePermission,
  platformRoutePermissionMap
} from './routePermissions';
export {
  createPlatformConsoleRouteChildren,
  getPlatformConsoleRouteAccess
} from './routes';
export { platformTenantSwitchPath } from './tenantSwitchPath';
export {
  platformConsolePages,
  TodosPage,
  IdentitySyncPage,
  DataRetentionPage,
  ImOperationsPage,
  ImConsolePage,
  ImChannelsPage,
  ImBindingsPage
} from './pages';
export const PublicReportSharePage = lazyPage<object>(() => import('./features/reporting/sharing/PublicReportSharePage').then(module => ({ default: module.PublicReportSharePage })));
export const SpreadsheetCanvasCompatibilityPage = lazyPage<object>(() => import('./features/reporting/spreadsheet-canvas/SpreadsheetCanvasCompatibilityPage').then(module => ({ default: module.SpreadsheetCanvasCompatibilityPage })));
export {
  buildPlatformConsoleMenuItems,
  PlatformConsoleLayout
} from './layout';
export {
  PlatformConsoleAuthProvider,
  useAuth as usePlatformConsoleAuth
} from './features/auth/AuthProvider';
export {
  configureAuthSessionStorage
} from './shared/api/authSessionStorage';
export type {
  ChangeOwnPasswordRequest,
  PermissionCode,
  PermissionFallback,
  PermissionMode,
  PermissionRequirement,
  PlatformConsoleArea,
  PlatformConsoleAuthState,
  PlatformConsoleMe,
  PlatformConsoleMenuItem,
  PlatformConsoleTenantContext,
  PlatformTenantType
} from './types';
export type {
  CreatePlatformConsoleRoutesOptions,
  PlatformConsolePageRegistry,
  PlatformConsoleRouteGuards,
  PlatformPermissionRouteProps,
  PlatformTenantTypeRouteProps
} from './routes';
export type { PlatformConsoleLayoutProps } from './layout';
export const ReportRuntime = lazyPage<import('./features/reporting/runtime/ReportRuntime').ReportRuntimeProps>(() => import('./features/reporting/runtime/ReportRuntime').then(module => ({ default: module.ReportRuntime })));
export { formatReportScalar } from './features/reporting/viewer/formatReportScalar';
export { projectSnapshotToWorkbook } from './features/reporting/viewer/snapshotWorkbookProjection';
export type { WorkbookViewerOptions } from './features/reporting/viewer/WorkbookViewerOptions';
export type { ReportRuntimeProps } from './features/reporting/runtime/ReportRuntime';
export { defaultReportRuntimeGateway } from './features/reporting/runtime/ReportRuntimeGateway';
export type { ReportRuntimeGateway, ReportRuntimeSnapshot } from './features/reporting/runtime/ReportRuntimeGateway';
export type { ProjectedCell, ProjectedRow, ProjectedSheet } from './features/reporting/viewer/snapshotWorkbookProjection';
export type { ReportExecutionGateway } from './features/reporting/execution/ReportRunPanel';
export type { ReportDefinitionPayload, ReportVersionDetail, ReportWorkbookViewDefinition } from './entities/reporting/definitionTypes';
export type { ReportExecutionView, SubmitReportExecutionPayload } from './entities/reporting/executionTypes';
export type { ReportScalar } from './entities/reporting/formulaTypes';
export type { ReportSnapshotView, ReportRepeatRowView, ReportTablePageRow, ReportExportView, CreateReportExportPayload } from './entities/reporting/snapshotTypes';
export type { PageResult } from './shared/api/pageTypes';

export { pauseAuthenticatedRequests as pausePlatformAuthenticatedRequests } from './shared/api/httpClient';

export { LedgerExplorer } from './features/ledger/LedgerExplorer';
export type { LedgerExplorerProps } from './features/ledger/LedgerExplorer';
export { defaultLedgerGateway } from './shared/api/ledgerApi';
export type { LedgerGateway, LedgerDefinitionView, LedgerQuery, LedgerPage, LedgerRow, LedgerValue, LedgerValueType, LedgerLineage, LedgerReference } from './features/ledger/types';

export { MetadataVersionDrawer } from './features/metadata-change/MetadataVersionDrawer';
export type { MetadataVersionDrawerProps, MetadataVersionDataSource, MetadataVersionPresentation, MetadataFieldPresentation } from './features/metadata-change/MetadataVersionDrawer';
export { MetadataRoutingPanel } from './features/metadata-change/MetadataRoutingPanel';
export type { RoutePolicyInput, RouteCondition, RouteDescriptor, RouteState, RouteDecision } from './entities/metadata-change/routingTypes';
export { CachePoliciesPage } from './pages';
export {
  buildDashboardRendererSlots,
  dashboardRendererCatalog,
  dashboardRendererContracts,
  dashboardRendererOptions,
  dashboardRendererSlots,
  registerDashboardRenderer,
  resolveDashboardRendererRegistration
} from './features/bi/dashboard-viewer/dashboardRenderers';
export type {
  DashboardRenderer,
  DashboardRendererContext,
  DashboardRendererContract,
  DashboardRendererDataSlot,
  DashboardRendererOptionField,
  DashboardRendererRegistration,
  DashboardRendererSlotValue
} from './features/bi/dashboard-viewer/dashboardRenderers';
export type {
  BiDashboardChartView,
  BiDashboardDefinition,
  BiDashboardWidget,
  BiWidgetResult
} from './entities/bi/dashboardTypes';

export { ActionPopconfirm } from './shared/design/ActionPopconfirm';
export { DesignProvider } from './shared/design/DesignProvider';
export { platformTheme } from './shared/design/theme';
export { useFeedback, useConfirmAction } from './shared/design/useFeedback';
export type { ConfirmActionOptions } from './shared/design/useFeedback';
export { useTenantMenu } from './features/auth/useTenantMenu';
export { reloadWithTenantMenuFocus } from './shared/utils/tenantSwitchFocus';
export { validateForm } from './shared/utils/formValidation';
export { useSubmissionLock } from './shared/hooks/useSubmissionLock';
export { useDraftNavigationGuard, DraftNavigationGuard, DraftRouteGuard, DraftNavigationProvider, useGuardedLogout, useTenantChangeGuard } from './shared/hooks/useDraftNavigationGuard';
export { ResponsiveTable } from './shared/ui/DataTableShell/ResponsiveTable';
export { TableLoadingStatus } from './shared/ui/DataTableShell/TableLoadingStatus';
export { DataTableShell } from './shared/ui/DataTableShell/DataTableShell';
export { useTableViewport } from './shared/ui/DataTableShell/useTableViewport';
export type { DataTablePagination, DataTableShellProps } from './shared/ui/DataTableShell/DataTableShell';
export { Toolbar } from './shared/ui/Toolbar/Toolbar';

export { useConsoleTab } from './shared/hooks/useConsoleTab';
export { NavigationMenu, NavigationSidebar, NavigationToggle, SkipToContent, useConsoleNavigation } from './shared/design/ConsoleNavigation';
export { MenuButton } from './shared/design/MenuButton';
export { UserMenu } from './shared/design/UserMenu';
export type { UserMenuItem } from './shared/design/UserMenu';
export { usePageFeedback } from './shared/design/usePageFeedback';
export { useEditorInteraction } from './shared/hooks/useEditorInteraction';
export { useRecoveryFocus } from './shared/hooks/useRecoveryFocus';
export { usePageRequest } from './shared/hooks/usePageRequest';
export { useResponsiveListFocus } from './shared/hooks/useResponsiveListFocus';
export { usePagedOptions } from './shared/hooks/usePagedOptions';
export { resourceSelectMenu } from './shared/ui/resourceSelectMenu';
export { useRequestEpoch } from './shared/hooks/useRequestEpoch';
export { ConsolePagination } from './shared/design/ConsolePagination';
export { DetailDrawer } from './shared/design/DetailDrawer';
export { lazyPage } from './shared/design/lazyPage';
export { preloadRoutePage } from './routePreload';

export { DashboardViewer } from './features/bi/dashboard-viewer/DashboardViewer';
export type { DashboardViewerApi } from './features/bi/dashboard-viewer/useDashboardViewer';
export { listPublishedDashboards, getSharedDashboard, querySharedDashboard } from './shared/api/biApi';

export { businessMenuDefinitions } from './iam/consoleMenuCatalog';

export { usePaginationState } from './shared/hooks/usePaginationState';
export { useDocumentTitle } from './shared/hooks/useDocumentTitle';
export { formatHkd } from './shared/utils/formatters';
export { StatusTag } from './shared/ui/StatusTag/StatusTag';
export type { StatusTone } from './shared/ui/StatusTag/StatusTag';

export { ConsoleTabs } from './shared/design/ConsoleTabs';
export { ConsoleTree, type ConsoleTreeNode } from './shared/design/ConsoleTree';
export { ConsolePageHeader } from './shared/design/ConsolePageHeader';
export type { ConsolePageHeaderProps } from './shared/design/ConsolePageHeader';
export { FilterPanel } from './shared/design/FilterPanel';
