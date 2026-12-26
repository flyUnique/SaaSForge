import { historyResult } from './history';
import { advance, MockFailure, record, type DemoRequest, type Fields } from './runtime';

import type { createCredentialsDemo } from './credentials';
import { localOpenSandboxRoute, openSandbox as provider, validateOpenSandbox } from './openSandbox';

const now = () => new Date().toISOString();
const audit = { createdByType: 'SYS_USER', createdById: '1001', updatedByType: 'SYS_USER', updatedById: '1001' };

export type SandboxConfig = ReturnType<typeof createSandboxConfig>;

export function createSandboxConfig(credentials: Pick<ReturnType<typeof createCredentialsDemo>, 'requireScoped'>) {
  const routeCredentials = new Map<unknown, string>();
  let sequence = 4000;
  const next = () => String(++sequence);
  const templates: Fields[] = [],
    profiles: Fields[] = [],
    providerRoutes: Fields[] = [];
  function checkRoute(body: Fields, routeId = body.routeId) {
    if (body.metadataScope === 'GLOBAL' && body.templateScope !== 'GLOBAL')
      throw new MockFailure('GLOBAL 执行路由只能绑定 GLOBAL Template');
    const template = templates.find(
      (item) =>
        item.metadataScope === body.templateScope &&
        item.code === body.templateCode &&
        item.version === body.templateVersion
    );
    if (!template) throw new MockFailure('绑定的 Sandbox Template 不存在或当前 App 不可见');
    if (!template.enabled) throw new MockFailure('绑定的 Sandbox Template 已禁用');
    if (validateOpenSandbox(body)) {
      const credentialId = routeId ? routeCredentials.get(routeId) : body.credentialId;
      if (!credentialId) throw new MockFailure('请选择路由凭据');
      credentials.requireScoped(body.metadataScope === 'APP' ? 'app' : 'platform', credentialId, 'API_KEY');
    }
  }

  function publish(list: Fields[], code: string, version: number, body: Fields) {
    const { metadataScope, enabled, expectedVersionNo } = body;
    const current = list.find(
      (item) => item.code === code && item.version === version && item.metadataScope === metadataScope
    );
    const versionNo = advance(String(current?.versionNo ?? '0'), expectedVersionNo);
    const id = current?.id ?? next();
    const entry: Fields = {
      ...audit,
      id,
      code,
      version,
      versionNo,
      metadataScope,
      appId: metadataScope === 'APP' ? '10' : undefined,
      enabled,
      createdAt: current?.createdAt ?? now(),
      updatedAt: now(),
      publishedAt: now(),
      digest: current?.digest ?? 'preview-' + id + '-' + versionNo
    };
    if (list === templates) {
      try {
        const snapshot = JSON.parse(String(body.templateSnapshot));
        if (!snapshot.runtimeContract || !snapshot.runtimeFamily) throw new Error();
      } catch {
        throw new MockFailure('请输入有效的模板运行契约');
      }
      entry.templateSnapshot = body.templateSnapshot;
    } else if (list === profiles)
      Object.assign(entry, {
        ttlSeconds: body.ttlSeconds,
        networkAllowed: body.networkAllowed,
        backgroundProcessAllowed: body.backgroundProcessAllowed
      });
    else {
      if (enabled || !current) checkRoute(body, current?.id);
      if (!current && body.credentialId) routeCredentials.set(id, String(body.credentialId));
      const template = record(
        templates,
        (item) =>
          item.metadataScope === body.templateScope &&
          item.code === body.templateCode &&
          item.version === body.templateVersion
      );
      Object.assign(entry, {
        templateCode: template.code,
        templateVersion: template.version,
        templateScope: template.metadataScope,
        templateAppId: template.appId,
        templateDigest: template.digest,
        routeDigest: entry.digest,
        providerCode: body.providerCode,
        protocolVersion: body.protocolVersion,
        routeSnapshot: body.routeSnapshot
      });
    }
    if (current) Object.assign(current, entry);
    else list.unshift(entry);
    return entry;
  }
  const initial = { enabled: true, expectedVersionNo: '0', metadataScope: 'APP' };
  publish(templates, 'base', 1, {
    ...initial,
    templateSnapshot: JSON.stringify({ runtimeContract: 'saasforge-sandbox-runtime-v1', runtimeFamily: 'GENERIC' })
  });
  publish(profiles, 'standard', 1, {
    ...initial,
    ttlSeconds: '3600',
    networkAllowed: false,
    backgroundProcessAllowed: true
  });
  publish(providerRoutes, 'local', 1, {
    ...initial,
    templateCode: 'base',
    templateVersion: 1,
    templateScope: 'APP',
    providerCode: provider.providerCode,
    protocolVersion: provider.protocolVersion,
    routeSnapshot: localOpenSandboxRoute
  });
  function handle(request: DemoRequest) {
    const { path, method, body, params } = request;
    if (path.startsWith('/metadata-changes/SANDBOX_')) {
      const [, , type, code] = path.split('/');
      const list =
        type === 'SANDBOX_TEMPLATE'
          ? templates
          : type === 'SANDBOX_PROFILE'
            ? profiles
            : type === 'SANDBOX_PROVIDER_ROUTE'
              ? providerRoutes
              : undefined;
      if (!list) return;
      const scope = params.get('metadataScope');
      return historyResult(
        request,
        () =>
          list
            .filter((item) => item.metadataScope === scope && item.code === decodeURIComponent(code))
            .map((item) => {
              const enabled = !!item.enabled;
              return {
                id: String(item.id),
                revisionNo: Number(item.version),
                versionNo: String(item.versionNo),
                snapshot: item,
                effective: enabled,
                status: enabled ? 'ENABLED' : 'DISABLED',
                actions: [
                  { action: enabled ? 'DISABLE' : 'ENABLE', label: enabled ? '禁用版本' : '启用版本', available: true }
                ],
                apply: () =>
                  Object.assign(item, {
                    enabled: !enabled,
                    versionNo: String(Number(item.versionNo) + 1),
                    updatedAt: now()
                  })
              };
            }),
        scope === 'APP' ? { scope, appId: '10' } : { scope: 'GLOBAL' }
      );
    }
    if (!path.startsWith('/sandbox/config/')) return;
    const [, , , resource, key, , version] = path.split('/');
    if (resource === 'providers') return [provider];
    if (resource === 'catalog') return { templates, profiles, providerRoutes };
    if (resource === 'provider-routes' && method === 'POST' && (key === 'validate' || key === 'test-connection')) {
      const testing = key === 'test-connection';
      try {
        checkRoute(body);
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
      const list =
        resource === 'templates'
          ? templates
          : resource === 'profiles'
            ? profiles
            : resource === 'provider-routes'
              ? providerRoutes
              : undefined;
      if (list) return publish(list, decodeURIComponent(key), Number(version), body);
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
    const template = resolve(templates, body.templateCode, body.templateVersion, body.templateScope);
    const profile = resolve(profiles, body.profileCode, body.profileVersion, body.profileScope);
    const route = resolve(providerRoutes, body.providerRouteCode, body.providerRouteVersion, body.providerRouteScope);
    if (
      template.digest !== route.templateDigest ||
      template.metadataScope !== route.templateScope ||
      template.code !== route.templateCode ||
      template.version !== route.templateVersion
    )
      throw new MockFailure('路由绑定的模板版本与所选模板不一致');
    return { template, profile, route };
  }
  return { handle, configuration };
}
