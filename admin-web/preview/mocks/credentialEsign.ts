import type {
  Credential,
  CredentialSigningAlgorithm
} from '../../../packages/platform-console/src/entities/credential/types';
import type {
  EsignProvider,
  EsignRegistration
} from '../../../packages/platform-console/src/shared/api/nativeCredentialProviderApi';
import { esignOrigin } from '../../../packages/platform-console/src/features/credentials/esignProviderRules';
import { requireActiveCredential, type createVisibleBindings } from './credentialBindings';
import { advance, MockFailure, record, type DemoRequest } from './runtime';

type Revision = EsignRegistration & {
  id: string;
  revision: string;
  outbound?: NonNullable<EsignProvider['outbound']>;
  callback?: NonNullable<EsignProvider['callback']>;
};

export function createEsignProviders(
  platform: Credential[],
  next: () => string,
  bindings: ReturnType<typeof createVisibleBindings>,
  algorithms: Map<string, CredentialSigningAlgorithm>
) {
  const revisions: Revision[] = [
    {
      id: '31',
      revision: '1',
      providerAppId: 'demo-sign',
      apiOrigin: 'https://sign.example.com:443',
      callbackUrl: 'https://callback.example.com/api/v1/esign/providers/esignbao/callback',
      authorizedApps: ['10'],
      configuration: {
        timeoutMillis: '10000',
        tlsMillis: '10000',
        urlTtlMillis: '1800000',
        maxDownloadBytes: '26214400',
        downloadHosts: [],
        uploadHosts: [],
        smsNotice: false
      }
    }
  ];
  let current = '31';
  let version = '1';
  let previousCallbackUntil: string | undefined;

  function usable(pin: Revision['callback']) {
    if (!pin) throw new MockFailure('请先完成凭据绑定');
    const item = requireActiveCredential(platform, pin.credentialId, 'SIGNING_KEY');
    if (item.currentVersion !== pin.materialVersion || bindings.find(pin.id)?.status !== 'ACTIVE')
      throw new MockFailure('凭据绑定已失效');
    return item.id;
  }

  function assertUnpinned(credential: Credential) {
    if (
      revisions.some((row) =>
        [row.outbound, row.callback].some(
          (pin) => pin?.credentialId === credential.id && pin.materialVersion === credential.currentVersion
        )
      )
    ) {
      throw new MockFailure('当前材料版本仍由签章供应商引用', 409, 'CREDENTIAL_MATERIAL_PINNED');
    }
  }

  function handle({ method, path, body }: DemoRequest) {
    const operation = path.split('/')[2];
    if (method === 'GET')
      return revisions.map((row) => ({
        ...row,
        selected: row.id === current,
        selectionVersion: version,
        previousCallbackUntil
      }));
    if (!operation && method === 'POST') {
      const data = body as EsignRegistration;
      const latest = revisions.find((row) => row.providerAppId === data.providerAppId);
      const revision = String(Number(latest?.revision ?? 0) + 1);
      if (!data.authorizedApps.length) throw new MockFailure('请选择授权 App');
      revisions.push({
        ...data,
        id: next(),
        revision,
        apiOrigin: esignOrigin(data.apiOrigin),
        authorizedApps: [...new Set(data.authorizedApps)].sort((a, b) => Number(BigInt(a) - BigInt(b)))
      });
      revisions.sort((a, b) =>
        a.providerAppId === b.providerAppId
          ? Number(b.revision) - Number(a.revision)
          : a.providerAppId < b.providerAppId
            ? -1
            : 1
      );
      return null;
    }
    if (method !== 'PUT') return;
    const row = record(revisions, (item) => item.id === body.providerId);
    if (operation === 'binding') {
      if (body.purpose !== 'OUTBOUND' && body.purpose !== 'CALLBACK') throw new MockFailure('用途无效');
      const key = body.purpose === 'OUTBOUND' ? 'outbound' : 'callback';
      if (row[key]) throw new MockFailure('用途已绑定', 409);
      const item = requireActiveCredential(platform, body.credentialId, 'SIGNING_KEY');
      if (item.currentVersion !== body.materialVersion || algorithms.get(item.id) !== 'NATIVE_HMAC_SHA256')
        throw new MockFailure('凭据材料或算法不匹配');
      const targetOrigin = key === 'outbound' ? row.apiOrigin : esignOrigin(new URL(row.callbackUrl).origin);
      const bound = bindings.bind({
        consumer: { type: 'ESIGNBAO_PROVIDER', id: row.id },
        purpose: 'ESIGNBAO_' + body.purpose + '_HMAC',
        credentialId: item.id,
        targetKind: 'HTTPS',
        targetOrigin
      });
      row[key] = {
        id: bound.id,
        credentialId: item.id,
        version: bound.versionNo,
        materialVersion: item.currentVersion
      };
    } else if (operation === 'selection') {
      const updated = advance(version, body.selectionVersion);
      if (row.id === current) return null;
      const now = Date.now();
      if (previousCallbackUntil && Date.parse(previousCallbackUntil) > now)
        throw new MockFailure('原回调凭据仍在过渡期', 409);
      if (!row.authorizedApps.length || usable(row.outbound) === usable(row.callback))
        throw new MockFailure('凭据绑定或 App 授权不完整');
      if (body.callbackOverlap) {
        const before = record(revisions, (item) => item.id === current);
        if (before.providerAppId !== row.providerAppId || before.callbackUrl !== row.callbackUrl)
          throw new MockFailure('回调配置不一致');
        usable(before.callback);
      }
      previousCallbackUntil = body.callbackOverlap ? new Date(now + 5 * 60 * 1000).toISOString() : undefined;
      current = row.id;
      version = updated;
    } else return;
    return null;
  }

  return { handle, assertUnpinned };
}
