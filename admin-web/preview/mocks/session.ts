import { cancelScan, externalLogin } from './externalLogin';
import { createMessagingCatalog } from './messaging';
import { disconnectTabs, installLinkedTabs, openConsoleTab, type LinkedIdentity } from './linkedTabs';
import { createSync } from './sync';
import { createCacheCatalog } from './cache';
import { createRetention } from './retention';
import { createManagedFunctions } from './managedFunctions';
import { createSandbox } from './sandbox';
import { createSandboxCatalog, createSandboxConfig } from './sandboxConfig';
import { createContractReleases } from './contractReleases';
import { createInitializationReleases } from './initializationReleases';
import { createContractApplication, createContracts } from './contracts';
import { createDocumentReleases } from './documentReleases';
import { createDocumentApplication, createDocuments } from './documents';
import { createNotificationApplication } from './notificationApplication';
import { createNotifications } from './notifications';
import { createWorkflowToolSamples } from './workflowToolSamples';
import { createWorkflowApplication } from './workflowApplication';
import { createWorkflowReleases } from './workflowReleases';
import { createWorkflows } from './workflows';
import { createAi, createAiCatalog, createModelGateway } from './ai';
import { createHttpProfiles } from './httpProfiles';
import { createIm } from './im';
import { createImChannels } from './imChannels';
import { createAgents } from './agents';
import { createParseProfileReleases } from './parseProfileReleases';
import { createParseProfiles } from './parseProfiles';
import { createParsing } from './parsing';
import { createPromptReleases } from './aiPromptReleases';
import { createReleaseCatalog } from './releaseCatalog';
import { createAgentApplication } from './agentCatalog';
import type { PublicationAccess } from './intelligencePublication';
import { createReleases } from './releases';
import { createReleaseTargets } from './releaseTargets';
import { createDirectory, type Directory } from './directory';
import { createTenantExecutions } from './tenantInitialization';
import { consoleApp, createTenantCatalog, createTenants, demoAdminUserId, demoTenantId } from './tenants';
import { createPermissionCatalog, createSecurity } from './security';
import { createExchange } from './exchange';
import { createExchangeApplication } from './exchangeCatalog';
import { createBiApplication, createBiDemo } from './bi';
import { createCredentialCatalog, createCredentialsDemo } from './credentials';
import { createFilesDemo } from './files';
import { createOperationsDemo } from './operations';
import { createReportsApplication, createReportsDemo } from './reports';
import { contentDigest, installMockTransport, MockFailure, type DemoRequest, type Fields } from './runtime';

let permissionsFor = createPermissionCatalog();
let cacheFor = createCacheCatalog();
function applicationCredentials() {
  const credentials = createCredentialCatalog([consoleApp.appId]).forApp(consoleApp.appId);
  return {
    credentials,
    targets: createReleaseTargets(credentials, consoleApp.appCode),
    messaging: createMessagingCatalog().forApp(credentials)
  };
}
let shared = applicationCredentials();
let imUpstreams = new Set<string>();
let exchangeApp = createExchangeApplication(consoleApp.appId);
let biApp = createBiApplication(consoleApp.appId);
let reportsApp = createReportsApplication(consoleApp.appId);
let sandboxCatalog = createSandboxCatalog();
let workflowApp = createWorkflowApplication(consoleApp);
let notificationApp = createNotificationApplication(consoleApp.appId);
let documentApp = createDocumentApplication(consoleApp.appId, demoTenantId);
let contractApp = createContractApplication(consoleApp.appId);
let parseProfiles: ReturnType<typeof createParseProfiles> | undefined;
let agentApp = createAgentApplication(consoleApp.appId);
let aiCatalog = createAiCatalog(consoleApp.appId, createModelGateway());
let tenantCatalog = createTenantCatalog();
let executions = createTenantExecutions(sessionFor);

function directoryFor(tenantId: string): Directory {
  return sessionFor(tenantId).directory;
}

// Public links have no tenant session. Use isolated fixtures for the two catalogue samples.
// Generated links still resolve through their originating tab, including revocation and expiry.
function createPublicViewers() {
  const { appId, appCode } = consoleApp;
  const files = createFilesDemo();
  const readOnly = (): never => {
    throw new MockFailure('分享页仅支持查看', 403);
  };
  const exchange = createExchange(
    '',
    files,
    createExchangeApplication(appId),
    { requireScoped: readOnly, materialPins: readOnly },
    () => false
  );
  const bi = createBiDemo(exchange, createBiApplication(appId));
  const reports = createReportsDemo(bi, files, createReportsApplication(appId), {
    tenantId: '',
    sourceAppCode: appCode,
    enqueue: readOnly
  });
  return {
    bi: bi.handle,
    reports: reports.handle,
    close() {
      reports.close();
      bi.close();
      files.close();
    }
  };
}

let publicViewers: ReturnType<typeof createPublicViewers> | undefined;

function createSession(tenantId: string) {
  const catalog = tenantCatalog;
  const tenant = () => catalog.context(tenantId);
  const directory = createDirectory(tenantId, permissionsFor, consoleApp.appId, catalog);
  const security = createSecurity(tenantId, permissionsFor, () => directory.profile(demoAdminUserId).permissionCodes);
  const canPublish: PublicationAccess = (permission, adminOnly) => {
    if (adminOnly && tenant().tenantType !== 'ADMIN') return false;
    const profile = directory.profile(demoAdminUserId);
    return profile.roleCodes.includes('SUPER_ADMIN') || profile.permissionCodes.includes(permission);
  };
  const ai = createAi(tenantId, aiCatalog, canPublish);
  const operations = createOperationsDemo(tenantId, consoleApp.appId);
  const credentials = createCredentialsDemo(operations.enqueue, shared.credentials);
  const httpProfiles = createHttpProfiles(credentials, operations.enqueue);
  const { messaging } = shared;
  const sandboxConfig = createSandboxConfig(credentials, consoleApp.appId, sandboxCatalog, canPublish);
  const isSuperAdmin = () => directory.profile(demoAdminUserId).roleCodes.includes('SUPER_ADMIN');
  const isPlatformAdmin = () => ['ADMIN', 'PLATFORM'].includes(tenant().tenantType) && isSuperAdmin();
  const cache = cacheFor(
    consoleApp.appId,
    (permission, global) => (!global || isSuperAdmin()) && canPublish(permission, global)
  );
  const agents = createAgents(
    { app: agentApp, tenantId, canPublish, isPlatformAdmin },
    ai,
    operations,
    credentials,
    sandboxConfig,
    permissionsFor
  );
  const files = createFilesDemo();
  parseProfiles ??= createParseProfiles(consoleApp.appId);
  const im = createIm(
    createImChannels({ tenantId, sourceAppId: consoleApp.appId }, imUpstreams, agents, directory, credentials),
    files
  );
  const notifications = createNotifications(
    notificationApp.forTenant(tenantId, files.describeUpload),
    messaging,
    operations.enqueue,
    directory,
    httpProfiles.notificationTarget,
    credentials,
    canPublish
  );
  const workflow = workflowApp.forTenant(tenant);
  const contracts = createContracts(tenantId, contractApp, files, operations.enqueue);
  const documents = createDocuments(files, tenantId, documentApp, contracts.referencesMapping);
  const documentReleases = createDocumentReleases(documentApp, canPublish, files, tenantId, consoleApp.appCode);
  const exchange = createExchange(tenantId, files, exchangeApp, credentials, isSuperAdmin);
  const bi = createBiDemo(exchange, biApp);
  const reports = createReportsDemo(bi, files, reportsApp, {
    tenantId,
    sourceAppCode: consoleApp.appCode,
    enqueue: operations.enqueue
  });
  return {
    resolvePreview: files.resolvePreview,
    enqueueForApp: operations.enqueueForApp,
    advanceJobs: operations.advance,
    directory,
    handlers: Promise.all([
      im.handle,
      ai.handle,
      createReleases(
        tenantId,
        createReleaseCatalog(
          tenant,
          reports,
          bi,
          exchange,
          () => catalog.activeForApp(consoleApp.appId).map((row) => String(row.tenantId)),
          sandboxConfig.releases,
          [
            ...agents.releases,
            cache.releases,
            createWorkflowReleases(workflow, canPublish),
            createParseProfileReleases(parseProfiles, canPublish),
            documentReleases,
            createContractReleases(contractApp, contracts, documentReleases, canPublish, consoleApp.appCode),
            createInitializationReleases(catalog, consoleApp, permissionsFor, canPublish),
            notifications.releases,
            createPromptReleases(ai, permissionsFor, canPublish)
          ]
        ),
        shared.targets,
        operations.enqueue
      ),
      createParsing(tenantId, parseProfiles, operations.enqueue, ai, credentials, files),
      agents.handle,
      createWorkflows(workflow, createWorkflowToolSamples(agents.availableCapabilities, operations)),
      notifications.handle,
      documentApp.ready().then(() => documents.handle),
      contracts.handle,
      sandboxConfig.ready.then((seed) => createSandbox(sandboxConfig, seed)),
      createManagedFunctions(),
      cache.handle,
      createRetention(tenantId, operations.enqueuePlatform),
      messaging.handle,
      createSync(tenantId, directory.users, catalog.accounts, operations.enqueue),
      security.handle,
      directory.handle,
      createTenants(tenantId, permissionsFor, executions, directoryFor, catalog),
      httpProfiles.handle,
      (request: DemoRequest) => operations.schedules.handle(request, httpProfiles.requireScheduleProfile),
      operations.handle,
      credentials.handle,
      files.handle,
      exchange.handle,
      reports.handle,
      bi.handle
    ]),
    close() {
      im.close();
      agents.close();
      credentials.close();
      reports.close();
      contracts.close();
      files.close();
      bi.close();
    }
  };
}

const sessions = new Map<string, ReturnType<typeof createSession>>();
let active = '';
let linked: LinkedIdentity | undefined;
// A demo password change only affects this tab until logout.
let changedPassword: string | undefined;
const nonce = crypto.randomUUID();
export async function matchesDemoPassword(value: unknown) {
  return changedPassword ? (await contentDigest([nonce, value])) === changedPassword : value === 'demo';
}
async function changePassword({ currentPassword, newPassword }: Fields) {
  const session = active;
  if (!session || !(await matchesDemoPassword(currentPassword))) throw new MockFailure('当前密码不正确');
  if (typeof newPassword !== 'string' || !newPassword) throw new MockFailure('请输入新密码');
  const next = await contentDigest([nonce, newPassword]);
  if (active !== session) throw new MockFailure('登录状态已变化', 409);
  changedPassword = next;
  return null;
}

function sessionFor(tenantId: string) {
  let session = sessions.get(tenantId);
  if (!session) {
    session = createSession(tenantId);
    sessions.set(tenantId, session);
  }
  return session;
}

export function followInNewTab(path: string) {
  const identity =
    linked ??
    (active
      ? {
          tenant: tenantCatalog.context(active),
          profile: sessionFor(active).directory.profile(demoAdminUserId)
        }
      : undefined);
  openConsoleTab(path, identity);
}

export function resolveArtifactSource({ fileCode, url }: { fileCode: string; url: string }) {
  if (!url.startsWith(new URL('./attachment.html#', location.href).href)) return url;
  const source = sessions.get(active)?.resolvePreview(fileCode, url);
  if (!source) throw new MockFailure('预览授权已失效', 410);
  return source;
}

export function selectDemoTenant(tenantId: string) {
  const profile =
    linked?.tenant.tenantId === tenantId ? linked.profile : sessionFor(tenantId).directory.profile(demoAdminUserId);
  if (active && active !== tenantId) {
    disconnectTabs();
    linked = undefined;
  }
  active = tenantId;
  return profile;
}

export function resetDemo() {
  disconnectTabs();
  cancelScan();
  sessions.forEach((session) => session.close());
  sessions.clear();
  publicViewers?.close();
  publicViewers = undefined;
  permissionsFor = createPermissionCatalog();
  cacheFor = createCacheCatalog();
  shared = applicationCredentials();
  imUpstreams = new Set<string>();
  exchangeApp = createExchangeApplication(consoleApp.appId);
  biApp = createBiApplication(consoleApp.appId);
  reportsApp = createReportsApplication(consoleApp.appId);
  sandboxCatalog = createSandboxCatalog();
  workflowApp = createWorkflowApplication(consoleApp);
  notificationApp = createNotificationApplication(consoleApp.appId);
  documentApp = createDocumentApplication(consoleApp.appId, demoTenantId);
  contractApp = createContractApplication(consoleApp.appId);
  parseProfiles = undefined;
  agentApp = createAgentApplication(consoleApp.appId);
  aiCatalog = createAiCatalog(consoleApp.appId, createModelGateway());
  tenantCatalog = createTenantCatalog();
  executions = createTenantExecutions(sessionFor);
  linked = undefined;
  changedPassword = undefined;
  active = '';
}

export function installDemo() {
  installMockTransport(async (request) => {
    if (request.path === '/auth/bootstrap' || request.path.startsWith('/auth/external/')) return externalLogin(request);
    if (request.path === '/auth/tenants' && request.method === 'GET' && active)
      return tenantCatalog.available(demoAdminUserId, consoleApp.appId);
    if (request.path === '/auth/password' && request.method === 'PUT') return changePassword(request.body);
    if (request.path.startsWith('/public/share-links/')) return (publicViewers ??= createPublicViewers()).bi(request);
    if (request.method === 'GET' && request.path.startsWith('/report-shares/'))
      return (publicViewers ??= createPublicViewers()).reports(request);
    const key = active;
    if (!key) throw new MockFailure('请先登录并选择租户', 401);
    // A platform administrator can follow a job running under a different tenant.
    await Promise.all(Array.from(sessions.values(), (state) => state.advanceJobs()));
    const session = sessionFor(key);
    for (const handle of await session.handlers) {
      const result = handle(request);
      if (result !== undefined) return result;
    }
  });
  linked = installLinkedTabs();
  return linked?.tenant;
}
