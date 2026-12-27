import type { ReleaseTargetView } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import type { CredentialApplication } from './credentials';
import { advance, MockFailure, pageOf, record, type DemoRequest } from './runtime';

export function createReleaseTargets(credentials: CredentialApplication) {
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
    credentials.app.bindings.unbind(slots.get(target.targetId));
    const binding = credentials.app.bindings.bind({
      consumer: { type: 'METADATA_RELEASE_TARGET', id: String(++slotSequence) },
      resource: { id: target.targetId, code: target.targetCode },
      purpose: 'RECEIVER_API_KEY',
      credentialId: target.credential.credentialId,
      targetOrigin
    });
    slots.set(target.targetId, binding.id);
  }
  bindTarget(targets[0]);
  function handle({ method, path, params, body }: DemoRequest) {
    const [, , , id, action] = path.split('/');
    if (method === 'GET') return pageOf(targets, params);
    if (!body.credentialId) throw new MockFailure('请选择目标 App 凭据');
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

  function destination(id: unknown) {
    const target = record(targets, (item) => item.targetId === id);
    if (!target.credential) throw new MockFailure('请选择目标 App 凭据');
    credentials.appCredential(target.credential.credentialId);
    return target.targetEnvironmentId;
  }
  return { targets, handle, destination };
}
