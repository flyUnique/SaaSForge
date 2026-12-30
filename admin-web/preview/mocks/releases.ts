import { isDevelopmentTenant } from './tenants';
import { notificationTopics } from './notificationSamples';
import type { createReleaseTargets } from './releaseTargets';
import type { Enqueue } from './operations';
import type { ReleaseRootInput } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { createReleaseCatalog, type ReleaseBundle } from './releaseCatalog';
import { receive, type Installation } from './releaseInstallation';
import { createApplications } from './releaseApplications';
import { MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

export function createReleases(
  tenantId: string,
  catalog: ReturnType<typeof createReleaseCatalog>,
  targetCatalog: ReturnType<typeof createReleaseTargets>,
  enqueue: Enqueue
) {
  const bundles: ReleaseBundle[] = [],
    installations: Installation[] = [];
  const application = createApplications(installations, catalog);
  const pushes = new Map<string, Fields>();
  function accept(bundle: ReleaseBundle, environment: string) {
    const item = receive(bundle, String(installations.length + 1), tenantId, enqueue, catalog);
    installations.unshift(item);
    bundle.pushCount = String(Number(bundle.pushCount) + 1);
    bundle.receivedCount = String(Number(bundle.receivedCount) + 1);
    return {
      targetEnvironmentId: environment,
      installationId: item.installation.installationId,
      state: item.installation.state
    };
  }
  async function seedHistory() {
    const development = isDevelopmentTenant(tenantId);
    const appCode = targetCatalog.appCode;
    const roots: ReleaseRootInput[] = [];
    // Each older package is a real, separately inspectable publication of this tenant's first revision.
    if (development) {
      const tenantCode = catalog.tenant().tenantCode;
      const sources = catalog.sources('MESSAGE_TEMPLATE', 'TENANT');
      for (const [topic] of [...notificationTopics].reverse()) {
        const resourceCode = 'task-' + topic;
        const version = sources
          .find((item) => item.code === resourceCode)
          ?.versions.find((v) => v.revision === '1' && v.lifecycle === 'PUBLISHED');
        if (version)
          roots.push({
            resourceType: 'MESSAGE_TEMPLATE',
            metadataScope: 'TENANT',
            resourceCode,
            localVersionId: version.id,
            appCode,
            tenantCode,
            originDomain: 'metadata'
          });
      }
    }
    // A tenant can sign in for the first time after the original sample version was archived.
    const sampleVersion = catalog.currentReport('ops-daily')?.head.currentPublishedVersionId;
    if (sampleVersion)
      roots.push({
        resourceType: 'REPORT_VERSION',
        metadataScope: 'APP',
        resourceCode: 'ops-daily',
        localVersionId: sampleVersion,
        appCode,
        originDomain: 'reporting'
      });
    const samples = await Promise.all(
      roots.map((root, index) =>
        catalog.build(
          [root],
          String(index + 1),
          development && root.resourceType === 'REPORT_VERSION' ? 'CURRENT_APP_DB' : undefined
        )
      )
    );
    samples.forEach((bundle, index) => {
      bundle.createdAt = new Date(Date.now() - (samples.length - index - 1) * 60000).toISOString();
      bundles.unshift(bundle);
      accept(bundle, 'testing');
    });
  }
  const initialized = seedHistory();
  function installedResources(params: URLSearchParams) {
    const type = params.get('resourceType');
    const ids = new Set(params.get('resourceIds')?.split(','));
    const ready = installations.filter((entry) => entry.installation.state === 'READY');
    const routes = type === 'REPORT_VERSION' ? ready.flatMap((entry) => entry.routes) : [];
    // Installations are newest first. An older active policy still applies if a newer package is only staged.
    return ready.flatMap(({ installation, prepared }) =>
      prepared.flatMap((item) => {
        if (item.resourceType !== type || !ids.delete(item.resourceId)) return [];
        const resourceId = item.resourceId;
        const routeStatus = routes.find((r) => r.resourceId === resourceId && r.status())?.status() ?? null;
        return [
          {
            resourceId,
            installationId: installation.installationId,
            installationState: installation.state,
            managed: !!routeStatus,
            routeStatus,
            ...application.status(item)
          }
        ];
      })
    );
  }
  async function handle(request: DemoRequest) {
    await initialized;
    const { method, path, body, params, headers } = request;
    const [, area, section, id, action] = path.split('/');
    if (path === '/installed-resources' && method === 'GET') return installedResources(params);
    if (area === 'metadata-version-routes') {
      for (const item of installations) {
        if (item.installation.state !== 'READY') continue;
        for (const route of item.routes) {
          const result = route.handle(request);
          if (result !== undefined) return result;
        }
      }
      throw new MockFailure('请从已安装的报表配置放量规则');
    }
    if (section === 'resources' || section === 'resource-types') return catalog.handle(request);
    if (section === 'targets') return targetCatalog.handle(request);
    if (section === 'bundles') {
      if (!id) {
        if (method === 'POST') {
          const bundle = await catalog.build(body.roots as ReleaseRootInput[], String(bundles.length + 1));
          bundles.unshift(bundle);
          return bundle;
        }
        const limit = Number(params.get('limit') ?? 20);
        const list = bundles.filter(
          (b) => !params.get('beforeId') || Number(b.bundleId) < Number(params.get('beforeId'))
        );
        return { items: list.slice(0, limit), nextBeforeId: list.length > limit ? list[limit - 1].bundleId : null };
      }
      const bundle = record(bundles, (b) => b.bundleId === id);
      if (action !== 'push') return bundle;
      const key = headers.get('Idempotency-Key')!;
      if (!pushes.has(key)) {
        pushes.set(key, accept(bundle, targetCatalog.destination(body.targetId)));
      }
      return pushes.get(key);
    }
    if (section === 'applications' || action === 'applications' || action === 'application-previews')
      return application.handle(request);
    if (section === 'installations') {
      if (!id)
        return pageOf(
          installations.map((i) => i.installation),
          params
        );
      const entry = record(installations, (i) => i.installation.installationId === id);
      if (action === 'bindings' && method === 'POST' && entry.requiresVariant()) {
        const bundle = record(bundles, (b) => b.bundleId === entry.installation.bundleId);
        const variant = receive(bundle, String(installations.length + 1), tenantId, enqueue, catalog);
        variant.bindings.push(
          ...entry.bindings.map((b) => ({ ...b, installationId: variant.installation.installationId }))
        );
        const saved = await variant.handle(request);
        installations.unshift(variant);
        return { ...saved, newVariant: true };
      }
      return entry.handle(request);
    }
  }
  return (request: DemoRequest) =>
    request.path === '/installed-resources' || /^\/metadata-(releases|version-routes)\//.test(request.path)
      ? handle(request)
      : undefined;
}
