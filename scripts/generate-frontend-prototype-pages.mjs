#!/usr/bin/env node
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

const root = resolve(import.meta.dirname, '..');
const source = 'admin-web/preview/prototype-manifest.json';
const manifest = JSON.parse(readFileSync(resolve(root, source), 'utf8'));
const workflowTemplates = ['workflows', 'workflowVersions', 'workflowSamples', 'workflowRuntime', 'workflowDesigner', 'workflowStart'];
const metadataReleases = ['releases', 'releasePreparation', 'releaseTargets', 'templateReleases', 'linkedTabs'];

// Each route opens its production component. Record the browser tests that
// exercise that flow so new routes cannot silently inherit an unrelated page.
const suites = [
  [/^(?:\/|login(?:\/.*)?|forbidden)$/, 'navigation'],
  [/^(?:platform\/)?account\/security$/, 'security', 'apiKeyActions', 'draftNavigation'],
  [/^rbac$/, 'directory', 'roleUsers', 'organizationEditor', 'draftNavigation'],
  [/^platform\/rbac$/, 'directory', 'tenantInitialization', 'tenantMembers', 'draftNavigation'],
  [/^dashboard(?:\/.*)?$/, 'bi', 'biDependencies', 'biWidgets', 'biSharing'],
  [/^share\/bi\/.*$/, 'bi', 'biSharing'],
  [/^platform\/reports$/, 'reports', 'reportCanvas', 'reportResources', 'draftNavigation'],
  [/^platform\/reports\/(?::reportId\/designer|:reportCode\/viewer)$/, 'reports', 'reportCanvas', 'reportResources'],
  [/^platform\/reports\/:reportCode\/published-designer$/, 'reports'],
  [/^(?:platform\/reports\/snapshots\/.*|share\/reports\/.*)$/, 'reports', 'reportResources'],
  [/^platform\/bi\/datasets(?:\/.*)?$/, 'bi', 'biDependencies', 'biMetadata', 'biSharing', 'exchange'],
  [/^platform\/bi\/(?:charts|semantics)(?:\/.*)?$/, 'bi', 'biDependencies', 'biMetadata'],
  [/^platform\/bi\/dashboards(?:\/.*)?$/, 'bi', 'biWidgets', 'biMetadata', 'biSharing'],
  [/^platform\/bi\/data-exchange$/, 'exchange', 'exchangeSource', 'exchangeScope', 'exchangeImport', 'exchangeRecovery', 'biDependencies', 'linkedTabs'],
  [/^platform\/bi\/data-exchange\/queries\/:queryId$/, 'exchange', 'biDependencies'],
  [/^platform\/bi\/data-exchange\/templates\/:templateId$/, 'exchangeImport'],
  [/^platform\/bi\/data-exchange\/sources\/:dataSourceId$/, 'exchange', 'exchangeSource', 'exchangeScope'],
  [/^platform\/todos$/, 'operations', 'workflowSamples'],
  [/^platform\/mcp-servers$/, 'operations', 'mcpServers'],
  [/^platform\/http-endpoint-profiles$/, 'httpProfiles', 'messagesHttp', 'messageAccounts', 'linkedTabs', 'draftNavigation'],
  [/^platform\/async-jobs$/, 'operations', 'workflowSamples', 'parsing', 'golden', 'httpProfiles', 'messagesHttp', 'linkedTabs', 'tenantInitialization', 'credentials', 'agentRuns', 'agentResources', 'studio', 'contractLayout', 'contracts', 'maintenance', 'messaging', 'parseTools', 'releases', 'schedules', 'scheduleFilters', 'messages'],
  [/^platform\/scheduled-tasks$/, 'schedules', 'scheduleFilters', 'httpProfiles', 'studio', 'overlayValidation', 'draftNavigation'],
  [/^platform\/workflow-templates$/, ...workflowTemplates, 'overlayValidation', 'draftNavigation'],
  [/^platform\/workflow-templates\/.+$/, ...workflowTemplates],
  [/^platform\/workflow-runs(?:\/.*)?$/, 'workflows', 'workflowSamples', 'workflowRuntime', 'workflowStart'],
  [/^platform\/compliance$/, 'security'],
  [/^platform\/permissions$/, 'security', 'tenantInitialization'],
  [/^platform\/contracts$/, 'contracts', 'documents', 'contractLayout', 'contractTemplates', 'contractIdentity', 'contractSign', 'contractSigners', 'templateReleases', 'draftNavigation'],
  [/^platform\/contracts\/instances$/, 'contracts', 'contractSign', 'contractSigners'],
  [/^platform\/document-templates$/, 'documents', 'contracts', 'templateReleases', 'draftNavigation'],
  [/^platform\/cache-policies$/, 'maintenance'],
  [/^platform\/data-retention$/, 'maintenance', 'draftNavigation'],
  [/^platform\/managed-function-routes$/, 'managedFunctions', 'maintenance'],
  [/^platform\/credentials$/, 'credentials', 'credentialOAuth', 'credentialProviders', 'credentialNative', 'parseSubscriptions', 'imChannels', 'httpProfiles', 'agentResources', 'agentRecovery', 'messagingConnections', 'messageAccounts', 'linkedTabs'],
  [/^platform\/(?:sandboxes|sandbox-configs)$/, 'sandbox', 'sandboxRoutes', 'sandboxConfig', 'sandboxProcesses', 'sandboxFiles', 'sandboxPorts'],
  [/^platform\/messages$/, 'messages', 'messagesHttp', 'messageTemplates', 'messageRules', 'messageRouting', 'messageAccounts', 'messageSignature', 'messageAttachments'],
  [/^platform\/messages\/records$/, 'messages', 'messagesHttp'],
  [/^platform\/file-parsing\/profiles(?:\/.*)?$/, 'parsing', 'golden', 'parseFlows', 'parseDiagnostics', 'parseProfiles', 'parseStageFlow'],
  [/^platform\/file-parsing\/requests$/, 'parsing', 'golden', 'parseFlows', 'parseDiagnostics', 'parseReview', 'overlayValidation'],
  [/^platform\/file-parsing\/delivery-subscriptions$/, 'parseSubscriptions', 'draftNavigation'],
  [/^platform\/file-parsing\/tools$/, 'parseTools', 'parseToolFields'],
  [/^platform\/file-parsing\/debug$/, 'golden', 'parseFlows', 'parseDiagnostics', 'parseNavigation'],
  [/^platform\/messaging(?:\/(?:bindings|connections))?$/, 'messaging', 'messagingRevisions', 'messagingConnections', 'messagesHttp'],
  [/^platform\/messaging\/subscriptions$/, 'messaging', 'messagingRevisions'],
  [/^platform\/user-sync$/, 'messaging', 'tenantMembers'],
  [/^platform\/metadata-releases$/, ...metadataReleases, 'overlayValidation', 'draftNavigation'],
  [/^platform\/metadata-releases\/.+$/, ...metadataReleases],
  [/^platform\/tenants$/, 'tenants', 'tenantInitialization', 'tenantAccess', 'tenantMembers', 'tenantLifecycle'],
  [/^platform\/tenant-app-initialization$/, 'tenants', 'tenantInitialization', 'tenantPublication', 'templateReleases'],
  [/^platform\/agents$/, 'agents', 'agentResources', 'agentScope', 'agentRuns', 'agentRecovery', 'studio', 'overlayValidation', 'draftNavigation'],
  [/^platform\/agents\/:definitionId\/studio$/, 'studio', 'agentResources', 'agentRecovery'],
  [/^platform\/ai\/models$/, 'ai', 'aiScope'],
  [/^platform\/ai\/use-cases$/, 'ai', 'aiScope', 'draftNavigation'],
  [/^platform\/ai\/invocations$/, 'ai', 'aiScope', 'studio'],
  [/^platform\/im(?:\/operations)?$/, 'im', 'imAccess'],
  [/^platform\/im\/bindings$/, 'imChannels'],
  [/^platform\/im\/channels$/, 'imChannels', 'agentScope']
];

const entries = manifest.entries.map(({ routePattern, previewPath, pageSource, componentName }) => {
  const matches = suites.filter(([pattern]) => pattern.test(routePattern));
  if (matches.length !== 1) throw new Error(`Expected one interaction suite mapping for ${routePattern}`);
  return {
    previewPath, routePattern, componentName, pageSource,
    rendering: 'production-component',
    tests: matches[0].slice(1).map((name) => `${name}.spec.ts`)
  };
});
const output = { generatedFrom: source, entries };
writeFileSync(resolve(root, 'admin-web/preview/prototype-page-map.json'), `${JSON.stringify(output, null, 2)}\n`);
console.log(`Generated page-specific mock mappings for ${entries.length} routes.`);
