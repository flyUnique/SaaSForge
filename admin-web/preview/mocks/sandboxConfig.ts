import { historyResult } from './history';
import { advance, MockFailure, record, type DemoRequest, type Fields } from './runtime';

const now = () => new Date().toISOString();
const provider = {
  providerCode: 'opensandbox',
  protocolVersion: 'opensandbox-v1',
  allowedScopes: ['GLOBAL', 'APP'],
  initialRouteSnapshot: JSON.stringify({ endpoint: 'https://sandbox.example.invalid', authMode: 'NONE' }),
  supportedOperations: [
    'SANDBOX_CREATE',
    'SANDBOX_PAUSE',
    'SANDBOX_RESUME',
    'SANDBOX_RENEW',
    'SANDBOX_KILL',
    'PROCESS_START',
    'FILE_READ',
    'FILE_WRITE',
    'PORT_EXPOSE'
  ],
  routeFields: [
    { name: 'endpoint', label: '服务地址', required: true, options: [] },
    { name: 'authMode', label: '认证模式', required: true, options: ['NONE', 'API_KEY'] }
  ]
};
const audit = { createdByType: 'SYS_USER', createdById: '1001', updatedByType: 'SYS_USER', updatedById: '1001' };

export type SandboxConfig = ReturnType<typeof createSandboxConfig>;

export function createSandboxConfig() {
  let sequence = 4000;
  const next = () => String(++sequence);
  const templates: Fields[] = [],
    profiles: Fields[] = [],
    providerRoutes: Fields[] = [];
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
    routeSnapshot: provider.initialRouteSnapshot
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
      const valid =
        body.providerCode === provider.providerCode &&
        body.protocolVersion === provider.protocolVersion &&
        !!body.routeSnapshot;
      return {
        valid,
        healthy: key === 'test-connection' ? valid : undefined,
        safeMessage: valid ? (key === 'validate' ? '路由配置有效' : '模拟连接正常') : '请检查执行服务与协议版本'
      };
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
