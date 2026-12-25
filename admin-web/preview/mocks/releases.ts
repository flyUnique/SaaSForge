import { demoTenants } from './tenants';
import type { createCredentialsDemo } from './credentials';
import type { Enqueue } from './operations';
import type {
  ReleaseRootInput,
  ReleaseTargetView
} from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { createReleaseCatalog, type ReleaseBundle } from './releaseCatalog';
import { receive, type Installation } from './releaseInstallation';
import { createApplications } from './releaseApplications';
import { advance, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

export function createReleases(
  tenantId: string,
  catalog: ReturnType<typeof createReleaseCatalog>,
  credentials: ReturnType<typeof createCredentialsDemo>,
  enqueue: Enqueue
) {
  const bundles: ReleaseBundle[] = [],
    installations: Installation[] = [];
  const application = createApplications(installations, catalog.local);
  const pushes = new Map<string, Fields>();
  const targets: ReleaseTargetView[] = [
    {
      targetId: '1',
      targetCode: 'test',
      targetEnvironmentId: 'testing',
      targetAppCode: 'demo',
      serviceBaseUrl: 'https://testing.example.invalid',
      status: 'ACTIVE',
      credential: credentials.appCredential(),
      versionNo: '1'
    }
  ];
  const slots = new Map<string, string>();
  let slotSequence = 23000;
  function bindTarget(target: ReleaseTargetView) {
    if (!target.credential) throw new MockFailure('请选择目标 App 凭据');
    const targetOrigin = new URL(target.serviceBaseUrl).origin;
    credentials.bindings.unbind(slots.get(target.targetId));
    const binding = credentials.bindings.bind({
      consumer: { type: 'METADATA_RELEASE_TARGET', id: String(++slotSequence) },
      resource: { id: target.targetId, code: target.targetCode },
      purpose: 'RECEIVER_API_KEY',
      credentialId: target.credential.credentialId,
      targetOrigin
    });
    slots.set(target.targetId, binding.id);
  }
  bindTarget(targets[0]);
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
  const initialized = catalog
    .build(
      [
        {
          resourceType: 'REPORT_VERSION',
          metadataScope: 'APP',
          resourceCode: 'ops-daily',
          localVersionId: '1',
          appCode: 'demo',
          originDomain: 'reporting'
        }
      ],
      '1',
      // This received package points to the source created by the default data-source action.
      demoTenants.find((t) => t.tenantId === tenantId)?.tenantCode === 'dev' ? 'CURRENT_APP_DB' : undefined
    )
    .then((bundle) => {
      bundles.push(bundle);
      accept(bundle, 'testing');
    });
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
    if (section === 'targets') {
      if (method === 'GET') return pageOf(targets, params);
      const credential = credentials.appCredential(body.credentialId);
      if (action === 'credential') {
        const target = record(targets, (t) => t.targetId === id);
        target.versionNo = advance(target.versionNo, body.expectedVersion);
        target.credential = credential;
        bindTarget(target);
        return target;
      }
      if (targets.some((t) => t.targetCode === body.targetCode || t.targetEnvironmentId === body.targetEnvironmentId))
        throw new MockFailure('目标代码或环境已登记');
      const target = {
        targetCode: String(body.targetCode),
        targetEnvironmentId: String(body.targetEnvironmentId),
        serviceBaseUrl: String(body.serviceBaseUrl),
        credential,
        targetId: String(targets.length + 1),
        targetAppCode: 'demo',
        versionNo: '1',
        status: 'ACTIVE'
      };
      bindTarget(target);
      targets.unshift(target);
      return target;
    }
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
      const target = record(targets, (t) => t.targetId === body.targetId);
      const key = headers.get('Idempotency-Key')!;
      if (!pushes.has(key)) {
        credentials.appCredential(target.credential?.credentialId);
        pushes.set(key, accept(bundle, target.targetEnvironmentId));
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
      if (
        action === 'bindings' &&
        method === 'POST' &&
        !['RECEIVED', 'BINDING_REQUIRED', 'READY_TO_INSTALL'].includes(entry.installation.state)
      ) {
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
