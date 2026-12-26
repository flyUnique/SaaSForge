import type { Credential } from '../../../packages/platform-console/src/entities/credential/types';
import { requireActiveCredential, type createVisibleBindings } from './credentialBindings';
import type { NativeOcrVendor } from '../../../packages/platform-console/src/shared/api/nativeOcrCredentialApi';
import { createStorageTargets } from './credentialStorage';
import type { HttpProviderRegistration } from '../../../packages/platform-console/src/shared/api/httpProviderCredentialApi';
import {
  httpProviderEndpoint,
  nativeOcrOrigin
} from '../../../packages/platform-console/src/features/credentials/credentialEndpoint';
import { advance, MockFailure, record, type DemoRequest, type Fields } from './runtime';

export function createCredentialProviders(platform: Credential[], bindings: ReturnType<typeof createVisibleBindings>) {
  let sequence = 5800;
  const next = () => String(++sequence);
  const providers: Fields[] = ['TENANT', 'APP', 'GLOBAL'].map((ownerScope) => ({
    id: next(),
    ownerScope,
    protocol: 'OPENAI_COMPATIBLE',
    providerCode: 'chat',
    revision: '1',
    endpoint: 'https://chat.example.com/v1',
    scheme: 'BEARER',
    canChange: true
  }));
  // The unique index includes the endpoint and revision, including historical revisions.
  function registrationKey(row: Fields) {
    return JSON.stringify([row.ownerScope, row.protocol, row.providerCode, row.endpoint, row.revision]);
  }
  const registered = new Set(providers.map(registrationKey));
  function register(row: Fields) {
    const key = registrationKey(row);
    if (registered.has(key)) throw new MockFailure('该服务商端点已注册');
    registered.add(key);
  }

  const storage = createStorageTargets(platform, next);
  const merchants: Fields[] = [
    {
      id: '21',
      merchantId: '100001',
      providerAppId: 'demo-app',
      endpoint: 'API',
      notifyUrl: 'https://payments.example.com/notify',
      merchantSerial: 'DEMO-01',
      providerSerial: 'DEMO-02'
    }
  ];
  const merchantSelection = { revisionId: '21', version: '1' };
  const signatures: Fields[] = [
    {
      id: '31',
      revision: '1',
      providerAppId: 'demo-sign',
      selected: true,
      apiOrigin: 'https://sign.example.com',
      callbackUrl: 'https://callback.example.com/sign',
      authorizedApps: ['10']
    }
  ];
  let signVersion = '1';
  const ocr: Fields[] = [
    {
      providerId: '41',
      revision: '1',
      version: '1',
      vendor: 'ALIYUN',
      origin: 'https://ocr-api.cn-shanghai.aliyuncs.com:443',
      region: 'cn-shanghai',
      state: 'STAGED',
      source: 'OPERATOR',
      appIds: ['10']
    }
  ];

  function binding(credentialId: unknown) {
    const item = requireActiveCredential(platform, credentialId);
    return { id: next(), version: '1', credentialId, materialVersion: item.currentVersion };
  }

  function http({ params, method, body, path }: DemoRequest) {
    const scope = params.get('ownerScope') ?? body.ownerScope;
    const rows = providers.filter((row) => row.ownerScope === scope);
    if (method === 'GET') return rows;
    if (path.endsWith('/unbind')) {
      const item = record(
        rows,
        (row) => row.bindingId === body.bindingId && row.bindingVersion === body.bindingVersion
      );
      bindings.unbind(item.bindingId);
      delete item.bindingId;
      delete item.bindingVersion;
      delete item.credentialId;
      return null;
    }
    if (method === 'POST') {
      const endpoint = httpProviderEndpoint(
        String(body.endpoint),
        body.protocol as HttpProviderRegistration['protocol']
      );
      const created = { ...body, endpoint, id: next(), revision: '1', canChange: true };
      register(created);
      providers.push(created);
      return created;
    }
    if (method !== 'PUT') return;
    const provider = record(rows, (row) => row.id === body.providerId);
    if (path.endsWith('/binding')) {
      if (provider.revision !== body.revision) throw new MockFailure('服务商版本已变化');
      if (provider.bindingId) throw new MockFailure('该服务商已绑定凭据');
      const bound = bindings.bind({
        consumer: { type: 'HTTP_PROVIDER', id: String(provider.id) },
        purpose:
          provider.protocol === 'MANAGED_FUNCTION_OPENAI' ? 'MANAGED_FUNCTION_LOCAL_OPENAI' : 'PROVIDER_AUTHORIZATION',
        credentialId: String(body.credentialId),
        targetOrigin: new URL(String(provider.endpoint)).origin
      });
      return Object.assign(provider, {
        bindingId: bound.id,
        bindingVersion: bound.versionNo,
        credentialId: bound.credentialId
      });
    }
    const revision = advance(String(provider.revision), body.expectedRevision);
    const endpoint = httpProviderEndpoint(
      String(body.endpoint),
      provider.protocol as HttpProviderRegistration['protocol']
    );
    if (provider.endpoint === endpoint && provider.scheme === body.scheme) return provider;
    register({ ...provider, endpoint, revision });
    bindings.unbind(provider.bindingId);
    return Object.assign(provider, {
      revision,
      endpoint,
      scheme: body.scheme,
      bindingId: null,
      bindingVersion: null,
      credentialId: null
    });
  }

  function handle(request: DemoRequest) {
    const { method, path, body } = request;
    const [, segment, id, operation, action, appId] = path.split('/');
    if (segment === 'credential-http-providers') return http(request);
    if (segment === 'platform-storage-targets') return storage.handle(request);
    if (segment === 'credential-wechat-merchants') {
      if (method === 'GET')
        return {
          selection: merchantSelection,
          revisions: merchants.map((row) => ({ ...row, selected: row.id === merchantSelection.revisionId }))
        };
      if (!id && method === 'POST') {
        const { merchantId, providerAppId, endpoint, notifyUrl, merchantSerial, providerSerial, aesOverlapUntil } =
          body;
        merchants.unshift({
          id: next(),
          merchantId,
          providerAppId,
          endpoint,
          notifyUrl,
          merchantSerial,
          providerSerial,
          aesOverlapUntil
        });
      } else if (id === 'selection') {
        merchantSelection.version = advance(merchantSelection.version, body.selectionVersion);
        merchantSelection.revisionId = String(body.revisionId);
      } else {
        const item = record(merchants, (row) => row.id === id);
        if (operation === 'app-grants') item.grant = body;
        else if (operation === 'bindings') item[action] = binding(body.credentialId);
        else return;
      }
      return null;
    }
    if (segment === 'credential-esignbao-providers') {
      if (method === 'GET') return signatures.map((row) => ({ ...row, selectionVersion: signVersion }));
      if (!id && method === 'POST') signatures.unshift({ ...body, id: next(), revision: '1', selected: false });
      else if (id === 'binding') {
        const target = record(signatures, (row) => row.id === body.providerId);
        const key = body.purpose === 'OUTBOUND' ? 'outbound' : 'callback';
        const value = binding(body.credentialId);
        if (body.materialVersion !== value.materialVersion) throw new MockFailure('凭据材料已更新，请重新选择');
        bindings.unbind((target[key] as Fields | undefined)?.id);
        const bound = bindings.bind({
          consumer: { type: 'ESIGNBAO_PROVIDER', id: String(target.id) },
          purpose: 'ESIGNBAO_' + body.purpose + '_HMAC',
          credentialId: String(value.credentialId),
          targetKind: 'NATIVE_PROVIDER'
        });
        target[key] = { ...value, id: bound.id, version: bound.versionNo };
      } else if (id === 'selection') {
        signVersion = advance(signVersion, body.selectionVersion);
        signatures.forEach((item) => {
          item.selected = item.id === body.providerId;
        });
      } else return;
      return null;
    }
    if (segment === 'platform-ocr-native-providers') {
      if (method === 'GET')
        return { providers: ocr.slice(0, 200), canBind: true, canManage: true, selectionRequiresRestart: true };
      if (!id && method === 'POST') {
        ocr.unshift({
          ...body,
          origin: nativeOcrOrigin(String(body.origin), body.vendor as NativeOcrVendor, String(body.region)),
          providerId: next(),
          revision: '1',
          version: '0',
          source: 'OPERATOR',
          state: 'STAGED',
          appIds: []
        });
        return null;
      }
      const item = record(ocr, (row) => row.providerId === id && row.revision === operation);
      const version = advance(String(item.version), body.expectedVersion);
      if (action === 'binding') {
        if (item.binding || item.state !== 'STAGED') throw new MockFailure('当前修订不可再次绑定', 409);
        const credential = requireActiveCredential(platform, body.credentialId, 'CLOUD_ACCESS_KEY');
        if (credential.cloudVendor !== item.vendor || credential.currentVersion !== body.materialVersion)
          throw new MockFailure('凭据不匹配', 409);
        item.binding = binding(body.credentialId);
      } else if (action === 'activate') {
        const current = item.binding as Fields | undefined;
        if (item.state !== 'STAGED' || !current || !(item.appIds as string[]).length)
          throw new MockFailure('请先绑定凭据和授权 App', 409);
        const credential = requireActiveCredential(platform, current.credentialId, 'CLOUD_ACCESS_KEY');
        if (credential.currentVersion !== current.materialVersion || credential.cloudVendor !== item.vendor)
          throw new MockFailure('凭据不匹配', 409);
        item.state = 'ACTIVE';
      } else if (action === 'app-grants') {
        const ids = new Set(item.appIds as string[]);
        if (appId) ids.delete(appId);
        else ids.add(String(body.appId));
        item.appIds = [...ids];
      } else return;
      item.version = version;
      return null;
    }
  }

  function assertUnpinned(credential: Credential) {
    storage.assertUnpinned(credential);
    if (
      ocr.some((row) => {
        const fixed = row.binding as Fields | undefined;
        return fixed?.credentialId === credential.id && fixed.materialVersion === credential.currentVersion;
      })
    )
      throw new MockFailure('当前材料版本仍由 OCR 修订引用', 409, 'CREDENTIAL_MATERIAL_PINNED');
  }
  return { handle, assertUnpinned };
}
