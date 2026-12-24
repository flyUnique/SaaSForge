import { advance, MockFailure, record, type DemoRequest, type Fields } from './runtime';

const root = '/notifications/sms-providers/tencent-cloud-credentials';
const origin = 'https://sms.tencentcloudapi.com';
export function createSmsProviders() {
  let seq = 10500;
  const next = () => String(++seq);
  const initial = {
    registrationId: next(),
    revision: '1',
    origin,
    region: 'ap-guangzhou',
    sdkAppId: '10001',
    sign: '演示通知',
    templateIds: ['1001'],
    ready: false
  };
  const providers: Array<{ providerId: string; providerCode: string; versionNo: string; revisions: Fields[] }> = [
    { providerId: '61', providerCode: 'notification', versionNo: '1', revisions: [initial] }
  ];
  const appGrants: Fields[] = [],
    appSelections: Fields[] = [];
  return ({ path, method, body }: DemoRequest) => {
    if (!path.startsWith(root)) return;
    const [, target, key, number, operation, action] = path.slice(root.length).split('/');
    if (method === 'GET') return { providers, appGrants, appSelections };
    if (!target && method === 'POST') {
      if (providers.some((item) => item.providerCode === body.providerCode)) throw new MockFailure('服务商编码重复');
      providers.unshift({
        providerId: next(),
        providerCode: String(body.providerCode),
        versionNo: '1',
        revisions: [{ ...body, origin, registrationId: next(), revision: '1', ready: false }]
      });
      return null;
    }
    if (target === 'app-grants' || target === 'app-selections') {
      const granting = target === 'app-grants';
      const list = granting ? appGrants : appSelections;
      const item = list.find((row) => row.appId === key && (!granting || row.providerId === body.providerId));
      const versionNo = item ? advance(String(item.versionNo), body.expectedVersion) : '1';
      const fields: Fields = { appId: key, providerId: body.providerId, versionNo };
      if (granting) fields.authorized = body.authorized;
      else {
        const selected = record(providers, (row) => row.providerId === body.providerId);
        const revision = record(selected.revisions, (row) => row.revision === body.revision && row.ready === true);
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
      provider.revisions.unshift({
        ...body,
        origin,
        registrationId: next(),
        revision: provider.versionNo,
        ready: false
      });
      return null;
    }
    if (operation !== 'binding') return;
    const revision = record(provider.revisions, (row) => row.revision === number);
    if (revision.bindingId !== body.expectedBindingId || revision.bindingVersion !== body.expectedBindingVersion)
      throw new MockFailure('绑定已更新，请刷新');
    const unbind = action === 'unbind';
    Object.assign(revision, {
      bindingId: unbind ? undefined : next(),
      bindingVersion: unbind ? undefined : '1',
      credentialId: unbind ? undefined : body.credentialId,
      ready: !unbind
    });
    return null;
  };
}
