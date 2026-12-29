import { canonicalRouteSnapshot, templateDefinition, profileDefinition, routeDefinition } from './sandboxDefinitions';
import { historyResult } from './history';
import { intelligenceAction, type PublicationAccess } from './intelligencePublication';
import { advance, domainLong, MockFailure, parseExactCommand, type DemoRequest, type Fields } from './runtime';

import type { createCredentialsDemo } from './credentials';
import { localOpenSandboxRoute, openSandbox as provider, validateOpenSandbox } from './openSandbox';

const now = () => new Date().toISOString();
const audit = { createdByType: 'SYS_USER', createdById: '1001', updatedByType: 'SYS_USER', updatedById: '1001' };

function sandboxSnapshot(type: string, item: Fields) {
  if (type === 'SANDBOX_TEMPLATE') {
    return { digest: item.digest, templateSnapshot: parseExactCommand(String(item.templateSnapshot)) };
  }
  if (type === 'SANDBOX_PROFILE') {
    return {
      digest: item.digest,
      ttlSeconds: domainLong(item.ttlSeconds),
      networkAllowed: item.networkAllowed,
      backgroundProcessAllowed: item.backgroundProcessAllowed
    };
  }
  return {
    templateScope: item.templateScope,
    templateAppId: domainLong(item.templateAppId) ?? null,
    templateCode: item.templateCode,
    templateVersion: item.templateVersion,
    templateDigest: item.templateDigest,
    providerCode: item.providerCode,
    protocolVersion: item.protocolVersion,
    routeDigest: item.routeDigest,
    routeSnapshot: parseExactCommand(String(item.routeSnapshot))
  };
}

type SandboxSeed = { template: Fields; profile: Fields; route: Fields };

function definitions() {
  return {
    templates: [] as Fields[],
    profiles: [] as Fields[],
    providerRoutes: [] as Fields[]
  };
}

type Collection = 'templates' | 'profiles' | 'providerRoutes';

type SandboxApp = ReturnType<typeof definitions> & { seed?: Promise<SandboxSeed> };

export function createSandboxCatalog() {
  let sequence = 4000;
  const next = () => String(++sequence);
  const global = definitions();
  const apps = new Map<string, SandboxApp>();
  return (appId: string) => {
    if (!appId) throw new MockFailure('缺少应用上下文');
    const app: SandboxApp = apps.get(appId) ?? definitions();
    apps.set(appId, app);
    return { app, global, next };
  };
}

export type SandboxConfig = ReturnType<typeof createSandboxConfig>;

export function createSandboxConfig(
  credentials: Pick<ReturnType<typeof createCredentialsDemo>, 'requireScoped' | 'materialPins'>,
  currentAppId: string,
  catalog: ReturnType<typeof createSandboxCatalog>,
  canPublish: PublicationAccess
) {
  const { app, global, next } = catalog(currentAppId);
  const visible = (kind: Collection) => [...app[kind], ...global[kind]];
  function owner(scope: unknown) {
    if (scope === 'APP') return app;
    if (scope === 'GLOBAL') return global;
    throw new MockFailure('请检查配置作用域');
  }
  const boundTemplate = (body: Fields) => {
    const template = owner(body.templateScope).templates.find(
      (item) => item.code === body.templateCode && item.version === body.templateVersion
    );
    if (!template) throw new MockFailure('绑定的 Sandbox Template 不存在或当前 App 不可见');
    return template;
  };
  const routeSlot = (routeId: unknown) => 'sandbox-route:' + String(routeId);
  const credentialScope = (scope: unknown) => (owner(scope) === app ? 'app' : 'platform');
  function checkRoute(body: Fields, routeId?: unknown) {
    if (body.metadataScope === 'GLOBAL' && body.templateScope !== 'GLOBAL')
      throw new MockFailure('GLOBAL 执行路由只能绑定 GLOBAL Template');
    const template = boundTemplate(body);
    if (!template.enabled) throw new MockFailure('绑定的 Sandbox Template 已禁用');
    const managed = validateOpenSandbox(body);
    const scope = credentialScope(body.metadataScope);
    if (routeId != null) {
      const route = owner(body.metadataScope).providerRoutes.find((item) => item.id === routeId);
      if (
        !route ||
        route.templateDigest !== template.digest ||
        route.providerCode !== body.providerCode ||
        route.protocolVersion !== body.protocolVersion ||
        route.routeSnapshot !== canonicalRouteSnapshot(body.routeSnapshot)
      )
        throw new MockFailure('路由与已发布的模板或配置不匹配');
      if (!managed) return;
      const pin = credentials.materialPins(scope).find(routeSlot(routeId));
      if (!pin || (body.credentialId != null && body.credentialId !== pin.id))
        throw new MockFailure('路由凭据与已发布版本不匹配');
      const credential = credentials.requireScoped(scope, pin.id, 'API_KEY');
      if (credential.currentVersion !== pin.currentVersion) throw new MockFailure('路由凭据材料版本不可用');
    } else if (managed) {
      if (!body.credentialId) throw new MockFailure('请选择路由凭据');
      credentials.requireScoped(scope, body.credentialId, 'API_KEY');
    }
  }

  async function publish(kind: Collection, code: string, version: number, body: Fields) {
    const { metadataScope, enabled, expectedVersionNo } = body;
    if (
      (metadataScope !== 'APP' && metadataScope !== 'GLOBAL') ||
      !/^[A-Za-z][A-Za-z0-9._-]*$/.test(code) ||
      !Number.isInteger(version) ||
      version <= 0 ||
      version > 2147483647
    )
      throw new MockFailure('请检查配置作用域、编码和版本');
    const appId = metadataScope === 'APP' ? currentAppId : undefined;
    const identity = [metadataScope, appId, code, version];
    const target = owner(metadataScope);
    const list = target[kind];
    const findCurrent = () => list.find((item) => item.code === code && item.version === version);
    const current = findCurrent();
    let definition;
    if (kind === 'templates') definition = await templateDefinition(identity, body.templateSnapshot);
    else if (kind === 'profiles') definition = await profileDefinition(identity, body);
    else {
      const template = boundTemplate(body);
      definition = await routeDefinition(identity, body, template);
      if (enabled || !current) checkRoute(body, current?.id);
    }
    // The browser digest is asynchronous. Recheck the version immediately before committing.
    const versionNo = advance(String(findCurrent()?.versionNo ?? '0'), expectedVersionNo);
    if (current && current.digest !== definition.digest) throw new MockFailure('已发布配置不可修改，请创建新版本', 409);
    const id = current?.id ?? next();
    const entry = {
      ...audit,
      ...definition,
      id,
      code,
      version,
      versionNo,
      metadataScope,
      appId,
      enabled,
      createdAt: current?.createdAt ?? now(),
      updatedAt: now(),
      publishedAt: now()
    };
    if (current) Object.assign(current, entry);
    else {
      // Candidate probes never retain a credential. Pin only after the version check succeeds.
      if (kind === 'providerRoutes' && body.credentialId)
        credentials.materialPins(credentialScope(metadataScope)).bind(routeSlot(id), body.credentialId, 'API_KEY');
      list.unshift(entry);
    }
    return entry;
  }

  async function initialize(): Promise<SandboxSeed> {
    const initial = { enabled: true, expectedVersionNo: '0', metadataScope: 'APP' };
    const template = await publish('templates', 'base', 1, {
      ...initial,
      templateSnapshot: JSON.stringify({ runtimeContract: 'saasforge-sandbox-runtime-v1', runtimeFamily: 'GENERIC' })
    });
    const profile = await publish('profiles', 'standard', 1, {
      ...initial,
      ttlSeconds: '3600',
      networkAllowed: false,
      backgroundProcessAllowed: true
    });
    const route = await publish('providerRoutes', 'local', 1, {
      ...initial,
      templateCode: 'base',
      templateVersion: 1,
      templateScope: 'APP',
      providerCode: provider.providerCode,
      protocolVersion: provider.protocolVersion,
      routeSnapshot: localOpenSandboxRoute
    });
    // Demo instances predate all edits, even when their tenant is opened later.
    return { template: { ...template }, profile: { ...profile }, route: { ...route } };
  }
  const ready = (app.seed ??= initialize());
  function handle(request: DemoRequest) {
    const { path, method, body, params } = request;
    if (path.startsWith('/metadata-changes/SANDBOX_')) {
      const [, , type, code] = path.split('/');
      const kind =
        type === 'SANDBOX_TEMPLATE'
          ? 'templates'
          : type === 'SANDBOX_PROFILE'
            ? 'profiles'
            : type === 'SANDBOX_PROVIDER_ROUTE'
              ? 'providerRoutes'
              : undefined;
      if (!kind) return;
      const scope = params.get('metadataScope');
      if (scope !== 'APP' && scope !== 'GLOBAL') throw new MockFailure('版本不存在', 404);
      const versions = owner(scope)[kind];
      return historyResult(
        request,
        () =>
          versions
            .filter((item) => item.code === decodeURIComponent(code))
            .map((item) => {
              const enabled = !!item.enabled;
              return {
                id: String(item.id),
                revisionNo: Number(item.version),
                versionNo: String(item.digest),
                snapshot: sandboxSnapshot(type, item),
                native: true,
                changedBy: item.updatedByType === 'SYS_USER' ? String(item.updatedById) : null,
                changedAt: String(item.updatedAt),
                status: enabled ? 'ENABLED' : 'DISABLED',
                actions: intelligenceAction(
                  enabled ? 'DISABLE' : 'ENABLE',
                  enabled ? '禁用版本' : '启用版本',
                  canPublish('sandbox:config:manage', false),
                  true
                ),
                apply: () =>
                  publish(kind, String(item.code), Number(item.version), {
                    ...item,
                    expectedVersionNo: item.versionNo,
                    enabled: !enabled
                  })
              };
            }),
        scope === 'APP' ? { scope, appId: currentAppId } : { scope }
      );
    }
    if (!path.startsWith('/sandbox/config/')) return;
    const [, , , resource, key, , version] = path.split('/');
    if (resource === 'providers') return [provider];
    if (resource === 'catalog')
      return {
        templates: visible('templates'),
        profiles: visible('profiles'),
        providerRoutes: visible('providerRoutes')
      };
    if (resource === 'provider-routes' && method === 'POST' && (key === 'validate' || key === 'test-connection')) {
      const testing = key === 'test-connection';
      try {
        checkRoute(body, body.routeId);
        return {
          valid: true,
          healthy: testing ? true : null,
          safeMessage: testing ? 'OpenSandbox lifecycle API is reachable' : '配置校验通过'
        };
      } catch (error) {
        if (!(error instanceof MockFailure)) throw error;
        return { valid: false, healthy: testing ? false : null, safeMessage: error.message };
      }
    }
    if (method === 'PUT') {
      const kind =
        resource === 'templates'
          ? 'templates'
          : resource === 'profiles'
            ? 'profiles'
            : resource === 'provider-routes'
              ? 'providerRoutes'
              : undefined;
      if (kind) return publish(kind, decodeURIComponent(key), Number(version), body);
    }
  }
  const resolve = (list: Fields[], code: unknown, version: unknown, scope?: unknown) => {
    const matches = list.filter(
      (item) => item.code === code && item.version === version && (scope === undefined || scope === item.metadataScope)
    );
    const item =
      matches.find((item) => item.metadataScope === 'APP') ?? matches.find((item) => item.metadataScope === 'GLOBAL');
    if (!item?.enabled) throw new MockFailure('所选配置不可用');
    return item;
  };
  function configuration(body: Fields) {
    const template = resolve(visible('templates'), body.templateCode, body.templateVersion, body.templateScope);
    const profile = resolve(visible('profiles'), body.profileCode, body.profileVersion, body.profileScope);
    const route = resolve(
      visible('providerRoutes'),
      body.providerRouteCode,
      body.providerRouteVersion,
      body.providerRouteScope
    );
    if (
      template.digest !== route.templateDigest ||
      template.metadataScope !== route.templateScope ||
      template.code !== route.templateCode ||
      template.version !== route.templateVersion
    )
      throw new MockFailure('路由绑定的模板版本与所选模板不一致');
    return { template, profile, route };
  }
  return { ready, handle, configuration };
}
