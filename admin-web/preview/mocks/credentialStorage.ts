import type { Credential } from '../../../packages/platform-console/src/entities/credential/types';
import type {
  StorageTargetRegistration,
  StorageTargetRevision
} from '../../../packages/platform-console/src/shared/api/platformStorageTargetApi';
import { requireActiveCredential } from './credentialBindings';
import { httpEndpoint } from './httpTarget';
import { advance, MockFailure, record, type DemoRequest } from './runtime';

type Revision = StorageTargetRegistration & Pick<StorageTargetRevision, 'revisionId' | 'binding' | 'canBind'>;

function validateTarget(target: StorageTargetRegistration) {
  const invalid = () => new MockFailure('存储目标参数无效', 400, 'FILE_STORAGE_TARGET_COORDINATES_INVALID');
  const region = /^[a-z0-9-]{1,64}$/;
  const url = httpEndpoint(target.endpoint);
  if (!/^https?:\/\/[^/?#]+\/?$/.test(target.endpoint) || target.endpoint.length > 2000 || !region.test(target.region))
    throw invalid();
  if (target.provider === 'MINIO') {
    if (url.protocol !== 'https:' && !['127.0.0.1', '[::1]'].includes(url.hostname)) throw invalid();
    if (
      !region.test(target.boundedReadRegion ?? '') ||
      !/^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$/.test(target.bucket) ||
      /\.\.|\.-|-\./.test(target.bucket) ||
      /^\d+\.\d+\.\d+\.\d+$/.test(target.bucket)
    )
      throw invalid();
  } else {
    const split = target.bucket.lastIndexOf('-');
    const name = split > 0 ? target.bucket.slice(0, split) : target.bucket;
    if (
      target.provider !== 'COS' ||
      target.boundedReadRegion != null ||
      url.protocol !== 'https:' ||
      !/^[a-z0-9][a-z0-9-]*$/.test(name) ||
      target.bucket.length > 255
    )
      throw invalid();
  }
}

export function createStorageTargets(platform: Credential[], next: () => string) {
  const initial = record(platform, (item) => item.kind === 'AWS_ACCESS_KEY');
  const revisions: Revision[] = [
    {
      revisionId: '12',
      provider: 'MINIO',
      bucket: 'archive',
      endpoint: 'https://archive.example.com',
      region: 'us-east-1',
      boundedReadRegion: 'us-east-1',
      canBind: true,
      binding: undefined
    },
    {
      revisionId: '11',
      provider: 'MINIO',
      bucket: 'documents',
      endpoint: 'https://storage.example.com',
      region: 'us-east-1',
      boundedReadRegion: 'us-east-1',
      canBind: false,
      binding: { id: '91', version: '1', credentialId: initial.id, materialVersion: initial.currentVersion }
    }
  ];
  let currentRevisionId = '11',
    selectionVersion = '1';

  function assertUnpinned(credential: Credential) {
    if (
      revisions.some(
        (row) =>
          row.binding?.credentialId === credential.id && row.binding.materialVersion === credential.currentVersion
      )
    )
      throw new MockFailure('当前材料版本仍由存储修订引用', 409, 'CREDENTIAL_MATERIAL_PINNED');
  }

  function handle({ path, method, body }: DemoRequest) {
    const [, , id, operation, action] = path.split('/');
    if (!id && method === 'GET')
      return {
        canRegister: true,
        canBind: true,
        currentRevisionId,
        selectionVersion,
        revisions: revisions.map((row) => ({
          ...row,
          unbindBlockedBy: row.revisionId === currentRevisionId ? 'CURRENT' : null
        }))
      };
    if (!id && method === 'POST') {
      const registration = body as StorageTargetRegistration;
      validateTarget(registration);
      revisions.unshift({ ...registration, revisionId: next(), canBind: true, binding: undefined });
      return null;
    }

    const conflict = () => new MockFailure('存储目标已变化', 409, 'FILE_STORAGE_SELECTION_CONFLICT');
    if (id === 'current' && method === 'PUT') {
      const target = record(revisions, (row) => row.revisionId === body.revisionId);
      const binding = target.binding;
      const version = advance(selectionVersion, body.expectedSelectionVersion);
      if (body.expectedCurrentRevisionId !== currentRevisionId || !binding || binding.id !== body.bindingId)
        throw conflict();
      const credential = record(platform, (row) => row.id === binding.credentialId);
      if (
        credential.status !== 'ACTIVE' ||
        credential.currentVersion !== binding.materialVersion ||
        (credential.expiresAt && Date.parse(credential.expiresAt) <= Date.now())
      )
        throw new MockFailure('此修订绑定的凭据不可用', 409, 'FILE_STORAGE_BINDING_INACTIVE');
      if (currentRevisionId !== target.revisionId) {
        currentRevisionId = target.revisionId;
        selectionVersion = version;
      }
      return null;
    }
    if (operation !== 'binding') return;
    const target = record(revisions, (row) => row.revisionId === id);
    if (action === 'unbind' && method === 'POST') {
      if (
        id === currentRevisionId ||
        !target.binding ||
        target.binding.id !== body.bindingId ||
        target.binding.version !== body.bindingVersion
      )
        throw conflict();
      // Binding generations are single-use even when the active association is removed.
      target.binding = undefined;
      return null;
    }
    if (!action && method === 'PUT') {
      if (!target.canBind || target.binding) throw conflict();
      const cos = target.provider === 'COS';
      const credential = requireActiveCredential(
        platform,
        body.credentialId,
        cos ? 'CLOUD_ACCESS_KEY' : 'AWS_ACCESS_KEY'
      );
      if (cos && credential.cloudVendor !== 'TENCENT') throw new MockFailure('请选择腾讯云凭据');
      target.binding = {
        id: next(),
        version: '0',
        credentialId: credential.id,
        materialVersion: credential.currentVersion
      };
      target.canBind = false;
      return null;
    }
  }
  return { handle, assertUnpinned };
}
