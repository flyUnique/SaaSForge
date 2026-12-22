import { isInternalId } from '../utils/internalId';

export type MetadataOwner =
  | { scope: 'GLOBAL'; appId: null; tenantId: null }
  | { scope: 'APP'; appId: string; tenantId: null }
  | { scope: 'TENANT'; appId: string; tenantId: string };

export type NativeMetadataRevision = { kind: 'COUNTER' | 'STATE_DIGEST'; value: string };

export function parseMetadataOwner(value: unknown): MetadataOwner {
  const raw = object(value);
  if (Object.keys(raw).length !== 3 || !Object.prototype.hasOwnProperty.call(raw, 'scope') || !Object.prototype.hasOwnProperty.call(raw, 'appId') || !Object.prototype.hasOwnProperty.call(raw, 'tenantId')) invalid();
  if (raw.scope === 'GLOBAL' && raw.appId === null && raw.tenantId === null) return { scope: 'GLOBAL', appId: null, tenantId: null };
  if (raw.scope === 'APP' && isInternalId(raw.appId) && raw.tenantId === null) return { scope: 'APP', appId: raw.appId, tenantId: null };
  if (raw.scope === 'TENANT' && isInternalId(raw.appId) && isInternalId(raw.tenantId)) return { scope: 'TENANT', appId: raw.appId, tenantId: raw.tenantId };
  return invalid();
}

export function parseNativeMetadataRevision(value: unknown): NativeMetadataRevision {
  const raw = object(value);
  if (Object.keys(raw).length !== 2 || typeof raw.value !== 'string') invalid();
  if (raw.kind === 'COUNTER' && (raw.value === '0' || isInternalId(raw.value))) return { kind: 'COUNTER', value: raw.value };
  if (raw.kind === 'STATE_DIGEST' && /^[a-f0-9]{64}$/.test(raw.value)) return { kind: 'STATE_DIGEST', value: raw.value };
  return invalid();
}

export function metadataOwnerIdentity(owner: MetadataOwner): string {
  return JSON.stringify([owner.scope, owner.appId, owner.tenantId]);
}

export function metadataResourceIdentity(key: { resourceType: string; resourceCode: string; owner: MetadataOwner }): string {
  return JSON.stringify([key.resourceType, metadataOwnerIdentity(key.owner), key.resourceCode]);
}

function object(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) invalid();
  return value as Record<string, unknown>;
}
function invalid(): never { throw new Error('元数据归属或版本契约无效'); }
