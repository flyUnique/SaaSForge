import { requestJson } from './httpClient';
import { arrayValue, enumValue, internalId, objectValue, textValue, versionString } from './strictValues';

const path = '/platform-storage-targets';
const providers = ['MINIO', 'COS'] as const;
const unbindBlocks = ['CURRENT', 'ORIGINAL_INVENTORY'] as const;

export type StorageTargetRegistration = {
  provider: typeof providers[number];
  bucket: string;
  endpoint: string;
  region: string;
  boundedReadRegion?: string;
};

function parseRevision(value: unknown) {
  const row = objectValue(value);
  if (typeof row.canBind !== 'boolean') throw new Error('Invalid storage binding permission');
  const binding = row.binding == null ? undefined : objectValue(row.binding);
  return {
    revisionId: internalId(row.revisionId), provider: enumValue(row.provider, providers),
    bucket: textValue(row.bucket), endpoint: textValue(row.endpoint), region: textValue(row.region),
    boundedReadRegion: row.boundedReadRegion == null ? undefined : textValue(row.boundedReadRegion),
    binding: binding && { id: internalId(binding.id), version: versionString(binding.version),
      credentialId: internalId(binding.credentialId), materialVersion: versionString(binding.materialVersion) },
    canBind: row.canBind,
    unbindBlockedBy: row.unbindBlockedBy == null ? undefined : enumValue(row.unbindBlockedBy, unbindBlocks)
  };
}

function parseTargets(value: unknown) {
  const state = objectValue(value);
  if (typeof state.canRegister !== 'boolean' || typeof state.canBind !== 'boolean') throw new Error('Invalid storage target permission');
  return {
    selectionVersion: versionString(state.selectionVersion),
    currentRevisionId: state.currentRevisionId == null ? undefined : internalId(state.currentRevisionId),
    canRegister: state.canRegister, canBind: state.canBind, revisions: arrayValue(state.revisions, parseRevision)
  };
}

export type StorageTargetRevision = ReturnType<typeof parseRevision>;
export type StorageTargetList = ReturnType<typeof parseTargets>;

export async function listPlatformStorageTargets() {
  return parseTargets(await requestJson<unknown>(path));
}

export async function registerPlatformStorageTarget(registration: StorageTargetRegistration) {
  await requestJson<unknown>(path, { method: 'POST', body: JSON.stringify(registration) });
}

export async function bindPlatformStorageTarget(revisionId: string, credentialId: string) {
  await requestJson<unknown>(`${path}/${revisionId}/binding`, {
    method: 'PUT', body: JSON.stringify({ credentialId })
  });
}

export async function selectPlatformStorageTarget(state: StorageTargetList, revision: StorageTargetRevision) {
  await requestJson<unknown>(`${path}/current`, {
    method: 'PUT', body: JSON.stringify({ revisionId: revision.revisionId, bindingId: revision.binding?.id,
      expectedCurrentRevisionId: state.currentRevisionId ?? null, expectedSelectionVersion: state.selectionVersion })
  });
}

export async function unbindPlatformStorageTarget(revision: StorageTargetRevision) {
  await requestJson<unknown>(`${path}/${revision.revisionId}/binding/unbind`, {
    method: 'POST', body: JSON.stringify({ bindingId: revision.binding?.id, bindingVersion: revision.binding?.version })
  });
}
