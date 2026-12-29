import type { ReleaseTargetView } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import {
  credentialEndpoint,
  credentialOrigin
} from '../../../packages/platform-console/src/features/credentials/credentialEndpoint';
import type { CredentialApplication } from './credentials';
import { advance, MockFailure, pageOf, record, type DemoRequest } from './runtime';

export function createReleaseTargets(credentials: CredentialApplication, appCode: string) {
  const targets: ReleaseTargetView[] = [
    {
      targetId: '1',
      targetCode: 'test',
      targetEnvironmentId: 'testing',
      targetAppCode: appCode,
      serviceBaseUrl: 'https://testing.example.invalid',
      status: 'ACTIVE',
      credential: credentials.appCredential(),
      versionNo: '0'
    }
  ];
  const slots = new Map<string, string>();
  // Even after replacement, the original credential remains dedicated to its destination.
  const claimed = new Map<string, string>();
  let slotSequence = 23000;
  function bindTarget(target: ReleaseTargetView) {
    if (!target.credential) throw new MockFailure('请选择目标 App 凭据');
    let endpoint: URL;
    try {
      endpoint = credentialEndpoint(target.serviceBaseUrl, 1000);
    } catch (error) {
      throw new MockFailure(
        error instanceof Error ? error.message : '目标服务地址无效',
        400,
        'METADATA_RELEASE_TARGET_URL_INVALID'
      );
    }
    const targetOrigin = credentialOrigin(endpoint);
    const destination = JSON.stringify([targetOrigin, target.targetEnvironmentId, target.targetAppCode]);
    const key = target.credential.credentialId;
    if (claimed.has(key) && claimed.get(key) !== destination) {
      throw new MockFailure(
        '此 App 凭据已用于其他发布目标，请为当前目标选择专用凭据',
        403,
        'METADATA_RELEASE_CREDENTIAL_DESTINATION_MISMATCH'
      );
    }
    claimed.set(key, destination);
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
  function snapshot(target: ReleaseTargetView): ReleaseTargetView {
    // Management reads the current name but the version verified when binding, even after expiry or disable.
    const { credential } = target;
    if (!credential) return target;
    const entry = record(credentials.app.entries, (row) => row.id === credential.credentialId);
    return { ...target, credential: { ...credential, name: entry.name } };
  }
  function handle({ method, path, params, body }: DemoRequest) {
    const [, , , id, action] = path.split('/');
    if (method === 'GET') return pageOf(targets.map(snapshot), params);
    if (!body.credentialId) throw new MockFailure('请选择目标 App 凭据');
    const credential = credentials.appCredential(body.credentialId);
    if (action === 'credential') {
      const target = record(targets, (t) => t.targetId === id);
      const versionNo = advance(target.versionNo, body.expectedVersion, 'METADATA_RELEASE_TARGET_VERSION_CONFLICT');
      const candidate = { ...target, credential, versionNo };
      bindTarget(candidate);
      return Object.assign(target, candidate);
    }
    if (targets.some((t) => t.targetCode === body.targetCode))
      throw new MockFailure('目标代码已存在，请使用其他代码或管理已有目标', 409, 'METADATA_RELEASE_TARGET_CODE_EXISTS');
    const target = {
      targetCode: String(body.targetCode),
      targetEnvironmentId: String(body.targetEnvironmentId),
      serviceBaseUrl: String(body.serviceBaseUrl),
      credential,
      targetId: String(targets.length + 1),
      targetAppCode: appCode,
      versionNo: '0',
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
  return { appCode, targets, handle, destination };
}
