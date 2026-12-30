import type { MetadataComparison, MetadataIdentity, MetadataRevision } from '../../entities/metadata-change/types';
import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery } from './pageTypes';
import { arrayValue, booleanValue, enumValue, integerValue, longString, objectValue, optionalId, optionalText, textValue } from './strictValues';

function base(identity: MetadataIdentity) { validateMetadataIdentity(identity); return `/metadata-changes/${encodeURIComponent(identity.resourceType)}/${encodeURIComponent(identity.resourceKey)}/versions`; }
export async function listMetadataVersions(identity: MetadataIdentity, page: PageQuery, signal?: AbortSignal) {
  const params = toPageQuerySearchParams(page); params.set('metadataScope', identity.scope);
  return parsePageResult(await requestJson<unknown>(`${base(identity)}?${params}`, { signal, cache: 'no-store' }), value => parseMetadataRevision(value, identity));
}
export async function getMetadataRevision(identity: MetadataIdentity, id: string, signal?: AbortSignal) {
  return parseMetadataRevision(await requestJson<unknown>(`${base(identity)}/${longString(id)}?metadataScope=${identity.scope}`, { signal }), identity, id);
}
export async function compareMetadataVersions(identity: MetadataIdentity, leftId: string, rightId: string): Promise<MetadataComparison> {
  const raw = objectValue(await requestJson<unknown>(`${base(identity)}/compare?metadataScope=${identity.scope}&leftId=${longString(leftId)}&rightId=${longString(rightId)}`));
  return parseMetadataComparison(raw, leftId, rightId);
}
export function parseMetadataComparison(value: unknown, leftId: string, rightId: string): MetadataComparison {
  const raw = objectValue(value);
  if (longString(raw.leftId) !== longString(leftId) || longString(raw.rightId) !== longString(rightId)) throw new Error("版本比较身份不匹配");
  return { leftId: longString(raw.leftId), rightId: longString(raw.rightId), compatible: booleanValue(raw.compatible),
    differences: arrayValue(raw.differences, item => { const row = objectValue(item); return { path: textValue(row.path), beforeJson: optionalText(row.beforeJson), afterJson: optionalText(row.afterJson) }; }) };
}
export function parseMetadataRevision(value: unknown, expected: MetadataIdentity, expectedId?: string): MetadataRevision {
  const r = objectValue(value), identity = objectValue(r.identity), snapshot = r.snapshot == null ? undefined : objectValue(r.snapshot);
  const parsed: MetadataRevision = { id: longString(r.id), identity: { scope: enumValue(identity.scope, ['APP', 'GLOBAL', 'TENANT']), appId: optionalId(identity.appId), tenantId: optionalId(identity.tenantId),
    resourceType: textValue(identity.resourceType), resourceKey: textValue(identity.resourceKey) }, versionNo: longString(r.versionNo, true),
    predecessorId: optionalId(r.predecessorId), operation: r.operation == null ? undefined : enumValue(r.operation, ['CREATE', 'UPDATE', 'DELETE', 'RESTORE', 'BASELINE'] as const),
    snapshot: snapshot && { schemaVersion: integerValue(snapshot.schemaVersion, 1), canonicalJson: textValue(snapshot.canonicalJson), digest: textValue(snapshot.digest) },
    restoredFromRevisionId: optionalId(r.restoredFromRevisionId), changedBy: optionalId(r.changedBy), entryAppId: optionalId(r.entryAppId),
    entryTenantId: optionalId(r.entryTenantId), changedAt: optionalText(r.changedAt), current: booleanValue(r.current), canRestore: booleanValue(r.canRestore),
    lifecycle: optionalText(r.lifecycle), versionLabel: optionalText(r.versionLabel), contentRevision: optionalText(r.contentRevision),
    effective: r.effective == null ? undefined : booleanValue(r.effective), restoreUnavailableReason: optionalText(r.restoreUnavailableReason) };
  validateMetadataIdentity(expected);
  const actual = parsed.identity;
  if (actual.scope !== expected.scope || actual.resourceType !== expected.resourceType || actual.resourceKey !== expected.resourceKey
    || (expected.appId !== undefined && actual.appId !== expected.appId)
    || (expected.tenantId !== undefined && actual.tenantId !== expected.tenantId)
    || (actual.scope !== 'TENANT' && actual.tenantId !== undefined)
    || (actual.scope === 'TENANT' && actual.tenantId === undefined)
    || (actual.scope === 'GLOBAL' && actual.appId !== undefined)
    || (actual.scope !== 'GLOBAL' && actual.appId === undefined)
    || (expectedId !== undefined && parsed.id !== longString(expectedId))) throw new Error('版本资源身份不匹配');
  return parsed;
}

export function validateMetadataIdentity(identity: MetadataIdentity) {
  enumValue(identity.scope, ['APP', 'GLOBAL', 'TENANT']);
  if (!textValue(identity.resourceType).trim() || !textValue(identity.resourceKey).trim()) throw new Error('版本资源身份缺失');
  if (identity.appId !== undefined) longString(identity.appId);
  if (identity.tenantId !== undefined) longString(identity.tenantId);
  if (identity.scope !== 'TENANT' && identity.tenantId !== undefined) throw new Error('租户作用域不匹配');
  if (identity.scope === 'GLOBAL' && identity.appId !== undefined) throw new Error('全局作用域不匹配');
}
