import { credentialExpiryNanos } from '../../../packages/platform-console/src/entities/credential/expiry';
import { createTenantSigning } from './credentialSigning';
import {
  createMaterialPins,
  createVisibleBindings,
  isCredentialActive,
  requireActiveCredential
} from './credentialBindings';
import { createSmsProviders } from './smsProviders';
import { createCredentialProviders, createHttpProviders } from './credentialProviders';
import {
  credentialKindsFor,
  type CredentialRecordScope,
  type CredentialKind,
  type Credential,
  type CredentialPayload
} from '../../../packages/platform-console/src/entities/credential/types';
import { createAuthorization } from './credentialAuthorization';
import { createExternalAccounts } from './externalAccounts';
import type { Enqueue } from './operations';
import {
  advance,
  nextRevision,
  keywordMatches,
  matchesFields,
  recentlyUpdatedFirst,
  record,
  MockFailure,
  pageOf,
  type Fields,
  type DemoRequest
} from './runtime';

const scopes: Record<string, CredentialRecordScope> = {
  credentials: 'tenant',
  'app-credentials': 'app',
  'platform-credentials': 'platform'
};

function effectiveExpiry(requested: string | undefined, material: CredentialPayload['material']) {
  const now = Date.now();
  const expiry = 'expiresAt' in material ? material.expiresAt : undefined;
  try {
    const requestedTime = requested == null ? null : credentialExpiryNanos(requested, now);
    const materialTime = expiry == null ? null : credentialExpiryNanos(expiry, now);
    return requestedTime !== null && (materialTime === null || requestedTime < materialTime) ? requested : expiry;
  } catch (error) {
    throw new MockFailure(error instanceof Error ? error.message : '到期时间无效', 400, 'CREDENTIAL_EXPIRY_INVALID');
  }
}

function catalog(scope: CredentialRecordScope, nextId: () => string): Credential[] {
  const instant = new Date().toISOString();
  const entries = credentialKindsFor(scope).map(
    (kind): Credential => ({
      id: nextId(),
      code: scope + '-' + kind.toLowerCase().replace(/_/g, '-'),
      name: kind === 'USERNAME_PASSWORD' ? '演示服务账号' : '演示 ' + kind,
      kind,
      ...(kind === 'CLOUD_ACCESS_KEY' ? { cloudVendor: 'ALIYUN' as const } : {}),
      status: 'ACTIVE',
      currentVersion: '1',
      policyGeneration: '1',
      versionNo: '1',
      createdAt: instant,
      updatedAt: instant
    })
  );
  if (scope === 'tenant') {
    for (const [kind, code, name] of [
      ['API_KEY', 'im-callback', '消息回调'],
      ['API_KEY', 'im-replacement', '备用连接'],
      ['SIGNING_KEY', 'im-outbound', '消息出站']
    ]) {
      const original = record(entries, (item) => item.kind === kind);
      entries.push({ ...original, id: nextId(), name, code });
    }
  }
  if (scope === 'app') {
    const key = record(entries, (item) => item.kind === 'API_KEY');
    entries.push({ ...key, id: nextId(), name: '验收环境 API Key', code: 'app-acceptance' });
  }
  if (scope === 'platform') {
    const cloud = record(entries, (row) => row.kind === 'CLOUD_ACCESS_KEY');
    for (const cloudVendor of ['TENCENT', 'VOLCENGINE', 'HUAWEI'] as const)
      entries.push({
        ...cloud,
        cloudVendor,
        id: nextId(),
        code: 'cloud-' + cloudVendor.toLowerCase(),
        name: '云服务 ' + cloudVendor
      });
    const signer = record(entries, (item) => item.kind === 'SIGNING_KEY');
    entries.push({ ...signer, id: nextId(), code: 'wechat-request', name: '商户签名演示' });
    entries.push({ ...signer, id: nextId(), code: 'esign-callback', name: '签章回调演示' });
  }
  return entries;
}

// Material, action history, references and HTTP registrations have the same owner.
// Only tenant-owned records are rebuilt for another tenant in the current application.
export function createCredentialCatalog(ocrAppIds: string[]) {
  let sequence = 1000,
    bindingId = 22000,
    providerId = 5803;
  const next = () => String(++sequence);
  const nextProvider = () => String(++providerId);
  function store(scope: CredentialRecordScope, initialId: string, start?: number) {
    const entries = catalog(scope, () => (start === undefined ? next() : String(start++)));
    const bindings = createVisibleBindings(() => String(++bindingId));
    const owner = { tenant: 'TENANT', app: 'APP', platform: 'GLOBAL' } as const;
    const http = createHttpProviders(owner[scope], entries, bindings, initialId, nextProvider);
    const versions: Fields[] = [];
    const actions: Fields[] = [];

    // Keep only summaries in the catalog and history, never input material.
    function track(item: Credential, type: string, fromMaterialVersion?: string) {
      const fields = { credentialId: item.id, id: next() };
      if (type === 'CREATE' || type === 'ROTATE')
        versions.push({
          ...fields,
          materialVersion: item.currentVersion,
          kind: item.kind,
          createdAt: item.updatedAt,
          expiresAt: item.expiresAt
        });
      actions.push({
        ...fields,
        type,
        occurredAt: item.updatedAt,
        fromMaterialVersion,
        toMaterialVersion: item.currentVersion
      });
    }
    entries.forEach((item) => track(item, 'CREATE'));
    return { entries, versions, actions, track, bindings, http, pins: createMaterialPins(entries) };
  }
  const platform = store('platform', '5803', 701);
  const providers = createCredentialProviders(platform.entries, platform.bindings, nextProvider, ocrAppIds);
  const sms = createSmsProviders(platform.entries);
  const apps = new Map<string, ReturnType<typeof store>>();
  function forApp(appId: string) {
    if (!appId) throw new MockFailure('缺少应用上下文');
    let app = apps.get(appId);
    if (!app) {
      app = apps.size ? store('app', nextProvider()) : store('app', '5802', 601);
      apps.set(appId, app);
    }
    const entries = app.entries;
    function appCredential(id?: unknown) {
      const entry = record(
        entries,
        (row) => row.kind === 'API_KEY' && (id ? row.id === id : row.code === 'app-api-key')
      );
      if (!isCredentialActive(entry))
        throw new MockFailure('发布目标的 App 凭据不可用，请重新选择', 409, 'CREDENTIAL_INACTIVE');
      return { credentialId: entry.id, name: entry.name, materialVersion: entry.currentVersion };
    }
    return { appId, platform, app, providers, sms, appCredential, next, tenant: () => store('tenant', '5801', 501) };
  }
  return { forApp };
}

export type CredentialApplication = ReturnType<ReturnType<typeof createCredentialCatalog>['forApp']>;

export function createCredentialsDemo(enqueue: Enqueue, application: CredentialApplication) {
  const { app, platform, providers, sms, appCredential, next } = application;
  const tenant = application.tenant();
  const stores = { tenant, app, platform };
  const { bindings } = tenant;
  const signing = createTenantSigning(tenant.entries, bindings);
  const oauth = createAuthorization(bindings, tenant.entries, (credential) =>
    tenant.track(credential, 'POLICY_CHANGE', credential.currentVersion)
  );
  const accounts = createExternalAccounts(tenant.entries, enqueue, oauth.requireConnection, bindings);

  function createEntry(
    scope: CredentialRecordScope,
    fields: Pick<Credential, 'code' | 'name' | 'kind' | 'cloudVendor' | 'expiresAt'>,
    material?: CredentialPayload['material']
  ) {
    const { entries, track } = stores[scope];
    if (entries.some((row) => row.code === fields.code)) throw new MockFailure('凭据编码已存在');
    const now = new Date().toISOString();
    const item: Credential = {
      ...fields,
      id: next(),
      status: 'ACTIVE',
      versionNo: '1',
      currentVersion: '1',
      policyGeneration: '1',
      createdAt: now,
      updatedAt: now
    };
    if (material && scope === 'tenant') {
      signing.replace(item.id, material);
      oauth.replace(item.id, material);
    } else if (material && scope === 'platform') providers.replace(item.id, material);
    entries.unshift(item);
    track(item, 'CREATE');
    return item;
  }

  function enrollProviderKey(provider: string, field: string) {
    // The demo has no provider material. Only the credential summary and creation history are visible.
    return createEntry('tenant', { code: 'im-' + crypto.randomUUID(), name: provider + ' · ' + field, kind: 'API_KEY' })
      .id;
  }

  function handle(request: DemoRequest) {
    const { path, params, method, body } = request;
    const [, segment, id, action] = path.split('/');
    if (segment === 'external-site-accounts' || segment === 'external-auth-challenges') return accounts.handle(request);
    if (segment === 'credential-oauth' || segment === 'credential-bindings') return oauth.handle(request);
    if (segment === 'credential-http-providers') {
      const owner = params.get('ownerScope') ?? body.ownerScope;
      if (owner === 'TENANT') return tenant.http(request);
      if (owner === 'APP') return app.http(request);
      if (owner === 'GLOBAL') return platform.http(request);
      throw new MockFailure('请选择服务商归属');
    }
    const scope = scopes[segment];
    if (!scope) return path.startsWith('/notifications/sms-providers/') ? sms(request) : providers.handle(request);
    const { entries, track, versions, actions, bindings } = stores[scope];
    if (!id && method === 'GET')
      return pageOf(
        entries
          .filter(
            (item) =>
              matchesFields(params, item, ['status', 'kind', 'cloudVendor']) &&
              keywordMatches(params, [item.code, item.name])
          )
          .sort(recentlyUpdatedFirst),
        params
      );
    const now = new Date().toISOString();
    if (!id && method === 'POST') {
      const { code, material, name, expiresAt } = body as CredentialPayload;
      return createEntry(
        scope,
        {
          code,
          name,
          kind: material.kind,
          cloudVendor: material.kind === 'CLOUD_ACCESS_KEY' ? material.vendor : undefined,
          expiresAt: effectiveExpiry(expiresAt, material)
        },
        material
      );
    }
    const item = record(entries, (row) => row.id === id);
    if (item.kind === 'OAUTH2_CLIENT' && action?.startsWith('oauth-')) return oauth.configure(item, request);
    if (method === 'GET') {
      if (!action) return item;
      if (action === 'versions' || action === 'actions')
        return (action === 'versions' ? versions : actions).filter((row) => row.credentialId === id);
      if (action === 'bindings')
        return bindings
          .forCredential(id)
          .filter((row) => row.consumer.type !== 'EXTERNAL_SITE_ACCOUNT' || accounts.exists(row.consumer.id));
      return;
    }
    if (item.status === 'REVOKED') throw new MockFailure('凭据已撤销');
    const versionNo = advance(item.versionNo, body.versionNo);
    const previousVersion = item.currentVersion;
    if (method === 'PUT' && !action) item.name = String(body.name);
    else if (method === 'POST' && action === 'versions') {
      const material = body.material as CredentialPayload['material'];
      const expiry = effectiveExpiry(body.expiresAt as string | undefined, material);
      stores[scope].pins.assertUnpinned(item);
      if (scope === 'platform') providers.assertUnpinned(item);
      // Release target slots always pin the material they verified. Other App bindings may follow rotations.
      if (
        scope === 'app' &&
        bindings
          .forCredential(id)
          .some((binding) => binding.status === 'ACTIVE' && binding.consumer.type === 'METADATA_RELEASE_TARGET')
      )
        throw new MockFailure('当前材料版本仍由发布目标引用', 409, 'CREDENTIAL_MATERIAL_PINNED');
      if (scope === 'tenant') {
        signing.replace(item.id, material);
        oauth.replace(item.id, material);
      } else if (scope === 'platform') providers.replace(item.id, material);
      item.currentVersion = nextRevision(item.currentVersion);
      item.expiresAt = expiry;
    } else if (method === 'POST' && ['activate', 'disable', 'revoke'].includes(action)) {
      item.status = action === 'activate' ? 'ACTIVE' : action === 'disable' ? 'DISABLED' : 'REVOKED';
    } else return;
    Object.assign(item, { versionNo, updatedAt: now });
    if (scope === 'tenant' && action) oauth.credentialChanged(item, action === 'versions');
    track(item, action === 'versions' ? 'ROTATE' : (action?.toUpperCase() ?? 'RENAME'), previousVersion);
    return item;
  }
  function requireScoped(scope: CredentialRecordScope, id: unknown, kind: CredentialKind) {
    return requireActiveCredential(stores[scope].entries, id, kind);
  }
  function requireTenant(id: string, kind: CredentialKind) {
    return requireScoped('tenant', id, kind);
  }
  return {
    handle,
    appCredential,
    requireScoped,
    materialPins: (scope: CredentialRecordScope) => stores[scope].pins,
    requireTenant,
    enrollProviderKey,
    requireConnection: oauth.requireConnection,
    bindings,
    signing,
    close: oauth.close
  };
}
