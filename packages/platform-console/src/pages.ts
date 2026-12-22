import { lazyPage } from './shared/design/lazyPage';
const MessagingWorkspacePage = lazyPage<object>(() => import('./pages/messaging/MessagingWorkspacePage').then(module => ({ default: module.MessagingWorkspacePage })));
const CredentialsPage = lazyPage<object>(() => import('./pages/credentials/CredentialsPage').then(module => ({ default: module.CredentialsPage })));
const HttpProfilesPage = lazyPage<object>(() => import('./pages/http-profiles/HttpProfilesPage').then(module => ({ default: module.HttpProfilesPage })));
const IdentitySyncPage = lazyPage<object>(() => import('./pages/identity-sync/IdentitySyncPage').then(module => ({ default: module.IdentitySyncPage })));
const DataRetentionPage = lazyPage<object>(() => import('./pages/data-retention/DataRetentionPage').then(module => ({ default: module.DataRetentionPage })));
const TodosPage = lazyPage<object>(() => import('./pages/todos/TodosPage').then(module => ({ default: module.TodosPage })));
const CachePoliciesPage = lazyPage<object>(() => import('./pages/cache-policies/CachePoliciesPage').then(module => ({ default: module.CachePoliciesPage })));
const ImOperationsPage = lazyPage<object>(() => import('./pages/im-console/ImOperationsPage').then(module => ({ default: module.ImOperationsPage })));
const ImChannelsPage = lazyPage<object>(() => import('./pages/im-console/ImAdministrationPages').then(module => ({ default: module.ImChannelsPage })));
const ImBindingsPage = lazyPage<object>(() => import('./pages/im-console/ImAdministrationPages').then(module => ({ default: module.ImBindingsPage })));
const ImConsolePage = lazyPage<object>(() => import('./pages/im-console/ImConsolePage').then(module => ({ default: module.ImConsolePage })));
const AccountSecurityPage = lazyPage<object>(() => import('./pages/account-security/AccountSecurityPage').then(module => ({ default: module.AccountSecurityPage })));
const AgentConsolePage = lazyPage<object>(() => import('./pages/agent-console/AgentConsolePage').then(module => ({ default: module.AgentConsolePage })));
const McpServersPage = lazyPage<object>(() => import('./pages/mcp-servers/McpServersPage').then(module => ({ default: module.McpServersPage })));
const AgentStudioPage = lazyPage<object>(() => import('./pages/agent-studio/AgentStudioPage').then(module => ({ default: module.AgentStudioPage })));
const AiInvocationsPage = lazyPage<object>(() => import('./pages/ai-invocations/AiInvocationsPage').then(module => ({ default: module.AiInvocationsPage })));
const AiModelsPage = lazyPage<object>(() => import('./pages/ai-models/AiModelsPage').then(module => ({ default: module.AiModelsPage })));
const AiUseCasesPage = lazyPage<object>(() => import('./pages/ai-use-cases/AiUseCasesPage').then(module => ({ default: module.AiUseCasesPage })));
const AsyncJobsPage = lazyPage<object>(() => import('./pages/async-jobs/AsyncJobsPage').then(module => ({ default: module.AsyncJobsPage })));
const AuditLogsPage = lazyPage<object>(() => import('./pages/audit-logs/AuditLogsPage').then(module => ({ default: module.AuditLogsPage })));
const BiChartEditorPage = lazyPage<object>(() => import('./pages/bi-charts/BiChartEditorPage').then(module => ({ default: module.BiChartEditorPage })));
const BiChartsPage = lazyPage<object>(() => import('./pages/bi-charts/BiChartsPage').then(module => ({ default: module.BiChartsPage })));
const BiDashboardDesignerPage = lazyPage<object>(() => import('./pages/bi-dashboard-designer/BiDashboardDesignerPage').then(module => ({ default: module.BiDashboardDesignerPage })));
const BiDashboardsPage = lazyPage<object>(() => import('./pages/bi-dashboards/BiDashboardsPage').then(module => ({ default: module.BiDashboardsPage })));
const BiDataExchangePage = lazyPage<object>(() => import('./pages/bi-data-exchange/BiDataExchangePage').then(module => ({ default: module.BiDataExchangePage })));
const ExchangeDataSourceWorkspacePage = lazyPage<object>(() => import('./pages/bi-data-exchange/ExchangeWorkspacePages').then(module => ({ default: module.ExchangeDataSourceWorkspacePage })));
const ExchangeQueryWorkspacePage = lazyPage<object>(() => import('./pages/bi-data-exchange/ExchangeWorkspacePages').then(module => ({ default: module.ExchangeQueryWorkspacePage })));
const ExchangeTemplateWorkspacePage = lazyPage<object>(() => import('./pages/bi-data-exchange/ExchangeWorkspacePages').then(module => ({ default: module.ExchangeTemplateWorkspacePage })));
const BiDatasetEditorPage = lazyPage<object>(() => import('./pages/bi-datasets/BiDatasetEditorPage').then(module => ({ default: module.BiDatasetEditorPage })));
const BiDatasetsPage = lazyPage<object>(() => import('./pages/bi-datasets/BiDatasetsPage').then(module => ({ default: module.BiDatasetsPage })));
const BiDimensionEditorPage = lazyPage<object>(() => import('./pages/bi-semantics/BiDimensionEditorPage').then(module => ({ default: module.BiDimensionEditorPage })));
const BiMetricEditorPage = lazyPage<object>(() => import('./pages/bi-semantics/BiMetricEditorPage').then(module => ({ default: module.BiMetricEditorPage })));
const BiSemanticsPage = lazyPage<object>(() => import('./pages/bi-semantics/BiSemanticsPage').then(module => ({ default: module.BiSemanticsPage })));
const DocumentTemplatesPage = lazyPage<object>(() => import('./pages/document-templates/DocumentTemplatesPage').then(module => ({ default: module.DocumentTemplatesPage })));
const ContractInstancesPage = lazyPage<object>(() => import('./pages/contracts/ContractsPage').then(module => ({ default: module.ContractInstancesPage })));
const ContractsPage = lazyPage<object>(() => import('./pages/contracts/ContractsPage').then(module => ({ default: module.ContractsPage })));
const FileParsingGoldenPage = lazyPage<object>(() => import('./pages/file-parsing-debug/FileParsingGoldenPage').then(module => ({ default: module.FileParsingGoldenPage })));
const FileParseDeliverySubscriptionsPage = lazyPage<object>(() => import('./pages/file-parsing-delivery/FileParseDeliverySubscriptionsPage').then(module => ({ default: module.FileParseDeliverySubscriptionsPage })));
const FileParsingProfilesPage = lazyPage<object>(() => import('./pages/file-parsing-profiles/FileParsingProfilesPage').then(module => ({ default: module.FileParsingProfilesPage })));
const FileParseProfileDetailPage = lazyPage<object>(() => import('./pages/file-parsing-profiles/FileParseProfileDetailPage').then(module => ({ default: module.FileParseProfileDetailPage })));
const FileParseProfileEditorPage = lazyPage<object>(() => import('./pages/file-parsing-profiles/FileParseProfileEditorPage').then(module => ({ default: module.FileParseProfileEditorPage })));
const FileParsingToolsPage = lazyPage<object>(() => import('./pages/file-parsing-tools/FileParsingToolsPage').then(module => ({ default: module.FileParsingToolsPage })));
const FileParsingRequestsPage = lazyPage<object>(() => import('./pages/file-parsing-requests/FileParsingRequestsPage').then(module => ({ default: module.FileParsingRequestsPage })));
const ManagedFunctionRoutesPage = lazyPage<object>(() => import('./pages/managed-function-routes/ManagedFunctionRoutesPage').then(module => ({ default: module.ManagedFunctionRoutesPage })));
const MetadataReleaseDetailPage = lazyPage<object>(() => import('./pages/metadata-releases/MetadataReleaseDetailPage').then(module => ({ default: module.MetadataReleaseDetailPage })));
const MetadataReleasesPage = lazyPage<object>(() => import('./pages/metadata-releases/MetadataReleasesPage').then(module => ({ default: module.MetadataReleasesPage })));
const MessageRecordsPage = lazyPage<object>(() => import('./pages/messages/MessagesPage').then(module => ({ default: module.MessageRecordsPage })));
const MessagesPage = lazyPage<object>(() => import('./pages/messages/MessagesPage').then(module => ({ default: module.MessagesPage })));
const PermissionsPage = lazyPage<object>(() => import('./pages/permissions/PermissionsPage').then(module => ({ default: module.PermissionsPage })));
const ReportDesignerPage = lazyPage<object>(() => import('./pages/reports/ReportDesignerPage').then(module => ({ default: module.ReportDesignerPage })));
const ReportsPage = lazyPage<object>(() => import('./pages/reports/ReportsPage').then(module => ({ default: module.ReportsPage })));
const ReportViewerPage = lazyPage<object>(() => import('./pages/reports/ReportViewerPage').then(module => ({ default: module.ReportViewerPage })));
const SandboxConfigsPage = lazyPage<object>(() => import('./pages/sandbox-configs/SandboxConfigsPage').then(module => ({ default: module.SandboxConfigsPage })));
const SandboxesPage = lazyPage<object>(() => import('./pages/sandboxes/SandboxesPage').then(module => ({ default: module.SandboxesPage })));
const ScheduledTasksPage = lazyPage<object>(() => import('./pages/scheduled-tasks/ScheduledTasksPage').then(module => ({ default: module.ScheduledTasksPage })));
const TenantAppInitializationPage = lazyPage<object>(() => import('./pages/tenant-app-initialization/TenantAppInitializationPage').then(module => ({ default: module.TenantAppInitializationPage })));
const TenantsPage = lazyPage<object>(() => import('./pages/tenants/TenantsPage').then(module => ({ default: module.TenantsPage })));
const WorkflowRunRuntimePage = lazyPage<object>(() => import('./pages/workflow-run-runtime/WorkflowRunRuntimePage').then(module => ({ default: module.WorkflowRunRuntimePage })));
const WorkflowRunsPage = lazyPage<object>(() => import('./pages/workflow-runs/WorkflowRunsPage').then(module => ({ default: module.WorkflowRunsPage })));
const WorkflowTemplateDesignerPage = lazyPage<object>(() => import('./pages/workflow-template-designer/WorkflowTemplateDesignerPage').then(module => ({ default: module.WorkflowTemplateDesignerPage })));
const WorkflowTemplatesPage = lazyPage<object>(() => import('./pages/workflow-templates/WorkflowTemplatesPage').then(module => ({ default: module.WorkflowTemplatesPage })));
import type { PlatformConsolePageRegistry } from './routes';

export const platformConsolePages: PlatformConsolePageRegistry = {
  IdentitySyncPage,
  DataRetentionPage,
  TodosPage,
  ScheduledTasksPage,
  HttpProfilesPage,
  MessagingWorkspacePage,
  CredentialsPage,
  AsyncJobsPage,
  AiInvocationsPage,
  AiUseCasesPage,
  AiModelsPage,
  AgentConsolePage,
  McpServersPage,
  AgentStudioPage,
  ImOperationsPage,
  ImConsolePage,
  ImChannelsPage,
  ImBindingsPage,
  SandboxConfigsPage,
  SandboxesPage,
  FileParsingRequestsPage,
  FileParseDeliverySubscriptionsPage,
  FileParsingProfilesPage,
  FileParseProfileDetailPage,
  FileParseProfileEditorPage,
  FileParsingToolsPage,
  FileParsingGoldenPage,
  ManagedFunctionRoutesPage,
  MetadataReleasesPage,
  MetadataReleaseDetailPage,
  WorkflowRunsPage,
  WorkflowRunRuntimePage,
  WorkflowTemplatesPage,
  WorkflowTemplateDesignerPage,
  AuditLogsPage,
  CachePoliciesPage,
  TenantsPage,
  TenantAppInitializationPage,
  PermissionsPage,
  ContractsPage,
  ContractInstancesPage,
  MessagesPage,
  MessageRecordsPage,
  DocumentTemplatesPage,
  AccountSecurityPage,
  BiDatasetsPage,
  BiDatasetEditorPage,
  BiDataExchangePage,
  ExchangeDataSourceWorkspacePage,
  ExchangeQueryWorkspacePage,
  ExchangeTemplateWorkspacePage,
  BiSemanticsPage,
  BiDimensionEditorPage,
  BiMetricEditorPage,
  BiChartsPage,
  BiChartEditorPage,
  BiDashboardsPage,
  BiDashboardDesignerPage,
  ReportsPage,
  ReportDesignerPage,
  ReportViewerPage
};

export {
  FileParseProfileDetailPage,
  FileParseProfileEditorPage,
  ExchangeDataSourceWorkspacePage,
  ExchangeQueryWorkspacePage,
  ExchangeTemplateWorkspacePage,
  IdentitySyncPage,
  DataRetentionPage,
  TodosPage,
  AccountSecurityPage,
  AgentConsolePage,
  McpServersPage,
  AgentStudioPage,
  ImOperationsPage,
  ImConsolePage,
  ImChannelsPage,
  ImBindingsPage,
  AiInvocationsPage,
  AiUseCasesPage,
  AiModelsPage,
  AsyncJobsPage,
  AuditLogsPage,
  CachePoliciesPage,
  BiChartEditorPage,
  BiChartsPage,
  BiDashboardDesignerPage,
  BiDashboardsPage,
  BiDataExchangePage,
  BiDatasetEditorPage,
  BiDatasetsPage,
  BiDimensionEditorPage,
  BiMetricEditorPage,
  BiSemanticsPage,
  DocumentTemplatesPage,
  ContractInstancesPage,
  ContractsPage,
  FileParseDeliverySubscriptionsPage,
  FileParsingProfilesPage,
  FileParsingToolsPage,
  FileParsingGoldenPage,
  FileParsingRequestsPage,
  ManagedFunctionRoutesPage,
  MetadataReleaseDetailPage,
  MetadataReleasesPage,
  MessageRecordsPage,
  MessagesPage,
  PermissionsPage,
  ReportDesignerPage,
  ReportsPage,
  ReportViewerPage,
  SandboxConfigsPage,
  SandboxesPage,
  ScheduledTasksPage,
  HttpProfilesPage,
  MessagingWorkspacePage,
  CredentialsPage,
  TenantAppInitializationPage,
  TenantsPage,
  WorkflowRunRuntimePage,
  WorkflowRunsPage,
  WorkflowTemplateDesignerPage,
  WorkflowTemplatesPage
};
