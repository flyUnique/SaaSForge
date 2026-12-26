import type { Credential } from '../../../packages/platform-console/src/entities/credential/types';
import { isCredentialActive, requireActiveCredential } from './credentialBindings';
import { advance, MockFailure, record, type DemoRequest, type Fields } from './runtime';

const root = '/notifications/sms-providers/tencent-cloud-credentials';
const origin = 'https://sms.tencentcloudapi.com';
export function createSmsProviders(platform: Credential[]) {
  let seq = 10500;
  const next = () => String(++seq);
  const initial = {
    registrationId: next(),
    revision: '1',
    origin,
    region: 'ap-guangzhou',
    sdkAppId: '10001',
    sign: '演示通知',
    templateIds: ['1001']
  };
  const providers: Array<{ providerId: string; providerCode: string; versionNo: string; revisions: Fields[] }> = [
    { providerId: '61', providerCode: 'notification', versionNo: '1', revisions: [initial] }
  ];
  const appGrants: Fields[] = [],
    appSelections: Fields[] = [];
  function ready(revision: Fields) {
    return platform.some(
      (credential) =>
        credential.id === revision.credentialId &&
        credential.cloudVendor === 'TENCENT' &&
        isCredentialActive(credential)
    );
  }
  return ({ path, method, body }: DemoRequest) => {
    if (!path.startsWith(root)) return;
    const [, target, key, number, operation, action] = path.slice(root.length).split('/');
    if (method === 'GET')
      return {
        providers: providers.map((provider) => ({
          ...provider,
          revisions: provider.revisions.map((row) => ({ ...row, ready: ready(row) }))
        })),
        appGrants,
        appSelections
      };
    if (!target && method === 'POST') {
      if (providers.some((item) => item.providerCode === body.providerCode))
        throw new MockFailure('服务商编码重复', 409);
      providers.push({
        providerId: next(),
        providerCode: String(body.providerCode),
        versionNo: '1',
        revisions: [{ ...body, origin, registrationId: next(), revision: '1' }]
      });
      return null;
    }
    if (target === 'app-grants' || target === 'app-selections') {
      const granting = target === 'app-grants';
      const list = granting ? appGrants : appSelections;
      const item = list.find((row) => row.appId === key && (!granting || row.providerId === body.providerId));
      const versionNo = advance(String(item?.versionNo ?? '0'), body.expectedVersion);
      const fields: Fields = { appId: key, providerId: body.providerId, versionNo };
      if (granting) fields.authorized = body.authorized;
      else {
        const selected = record(providers, (row) => row.providerId === body.providerId);
        if (
          !appGrants.some(
            (grant) => grant.appId === key && grant.providerId === selected.providerId && grant.authorized
          )
        )
          throw new MockFailure('请先授权当前 App', 403);
        const revision = record(selected.revisions, (row) => row.revision === body.revision && ready(row));
        Object.assign(fields, { registrationId: revision.registrationId, revision: revision.revision });
      }
      if (item) Object.assign(item, fields);
      else list.push(fields);
      return null;
    }
    const provider = record(providers, (item) => item.providerId === target);
    if (key !== 'revisions') return;
    if (!number && method === 'PUT') {
      provider.versionNo = advance(provider.versionNo, body.expectedVersion);
      provider.revisions.push({
        ...body,
        origin,
        registrationId: next(),
        revision: provider.versionNo
      });
      return null;
    }
    if (operation !== 'binding') return;
    const revision = record(provider.revisions, (row) => row.revision === number);
    if (revision.bindingId !== body.expectedBindingId || revision.bindingVersion !== body.expectedBindingVersion)
      throw new MockFailure('绑定已更新，请刷新');
    const unbind = action === 'unbind';
    if (!unbind && requireActiveCredential(platform, body.credentialId, 'CLOUD_ACCESS_KEY').cloudVendor !== 'TENCENT')
      throw new MockFailure('请选择腾讯云凭据');
    Object.assign(revision, {
      bindingId: unbind ? undefined : next(),
      bindingVersion: unbind ? undefined : '1',
      credentialId: unbind ? undefined : body.credentialId
    });
    return null;
  };
}
