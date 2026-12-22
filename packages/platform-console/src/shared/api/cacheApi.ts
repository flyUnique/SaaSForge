import { metadataScopeField } from './metadataScopeContract';
import type { CacheMode, CachePolicy, CachePolicyRecord, CachePolicyPublication, CacheRuntime, CacheSaveResult, CacheScene } from '../../entities/cache/types';
import type { MetadataScope } from '../../entities/metadata-change/types';
import { requestJson } from './httpClient';
import { arrayValue, booleanValue, enumValue, integerValue, longString, objectValue, optionalId, optionalText, textValue } from './strictValues';
const modes: readonly CacheMode[] = ['OFF', 'LOCAL', 'REDIS', 'TIERED'];
export async function listCacheScenes(): Promise<CacheScene[]> {
  return arrayValue(await requestJson<unknown>('/cache/scenes'), value => {
    const r = objectValue(value);
    return { code: textValue(r.code), displayName: textValue(r.displayName), resourceType: optionalText(r.resourceType) ?? null,
      exactReadOnlyContent: booleanValue(r.exactReadOnlyContent), allowedModes: arrayValue(r.allowedModes, mode => enumValue(mode, modes)),
      maximumTtlSeconds: integerValue(r.maximumTtlSeconds, 1), maximumEntries: integerValue(r.maximumEntries, 1),
      maximumWeightBytes: longString(r.maximumWeightBytes), maximumEntryBytes: integerValue(r.maximumEntryBytes, 1),
      allowNegative: booleanValue(r.allowNegative), redisAvailable: booleanValue(r.redisAvailable), defaultPolicy: parsePolicy(r.defaultPolicy) };
  });
}
export async function listCachePolicies(metadataScope: MetadataScope): Promise<CachePolicyRecord[]> {
  return arrayValue(await requestJson<unknown>(`/cache/policies?metadataScope=${metadataScope}`), value => {
    const r = objectValue(value);
    return { id: longString(r.id), metadataScope: metadataScopeField(r, ['APP', 'GLOBAL']), appId: optionalId(r.appId), sceneCode: textValue(r.sceneCode),
      draftRevisionId: optionalId(r.draftRevisionId), publishedRevisionId: optionalId(r.publishedRevisionId),
      policy: parsePolicy(r.policy), versionNo: longString(r.versionNo, true), createdBy: longString(r.createdBy), updatedBy: longString(r.updatedBy),
      createdAt: textValue(r.createdAt), updatedAt: textValue(r.updatedAt) };
  });
}
export async function listCachePolicyPublications(metadataScope: MetadataScope): Promise<CachePolicyPublication[]> {
  return arrayValue(await requestJson<unknown>(`/cache/policy-publications?metadataScope=${metadataScope}`), value => {
    const r = objectValue(value);
    return { sceneCode: textValue(r.sceneCode), versionNo: longString(r.versionNo, true),
      draftRevisionId: optionalId(r.draftRevisionId), publishedRevisionId: optionalId(r.publishedRevisionId) };
  });
}
export async function saveCachePolicy(metadataScope: MetadataScope, scene: string, policy: CachePolicy, expectedVersion: string) {
  return parseSave(await requestJson<unknown>(`/cache/policies/${encodeURIComponent(scene)}?metadataScope=${metadataScope}`, { method: 'PUT', body: JSON.stringify({ policy: parsePolicy(policy), expectedVersion: longString(expectedVersion, true) }) }));
}
export async function removeCachePolicyOverride(scene: string, expectedVersion: string) {
  return parseSave(await requestJson<unknown>(`/cache/policies/${encodeURIComponent(scene)}?metadataScope=APP&expectedVersion=${longString(expectedVersion)}`, { method: 'DELETE' }));
}
export async function restoreCachePolicy(metadataScope: MetadataScope, scene: string, metadataRevisionId: string, expectedVersion: string) {
  return parseSave(await requestJson<unknown>(`/cache/policies/${encodeURIComponent(scene)}/restore?metadataScope=${metadataScope}`, { method: 'POST', body: JSON.stringify({ metadataRevisionId: longString(metadataRevisionId), expectedVersion: longString(expectedVersion, true) }) }));
}
export async function getCacheRuntime(metadataScope: MetadataScope): Promise<CacheRuntime> {
  const raw = objectValue(await requestJson<unknown>(`/cache/runtime?metadataScope=${metadataScope}`));
  return { clusterStatus: enumValue(raw.clusterStatus, ['UNKNOWN']), observedNodes: arrayValue(raw.observedNodes, value => {
    const r = objectValue(value); return { nodeId: textValue(r.nodeId), current: booleanValue(r.current), observedAt: textValue(r.observedAt),
      verifiedAt: textValue(r.verifiedAt), appliedRevision: longString(r.appliedRevision, true), status: enumValue(r.status, ['OFF', 'APPLIED', 'STALE']), failureCode: optionalText(r.failureCode) };
  }) };
}
function parsePolicy(value: unknown): CachePolicy {
  const r = objectValue(value);
  return { mode: enumValue(r.mode, modes), localTtlSeconds: integerValue(r.localTtlSeconds, 1), redisTtlSeconds: integerValue(r.redisTtlSeconds, 1),
    negativeTtlSeconds: integerValue(r.negativeTtlSeconds), maximumEntries: integerValue(r.maximumEntries, 1), maximumWeightBytes: longString(r.maximumWeightBytes),
    maximumEntryBytes: integerValue(r.maximumEntryBytes, 1), allowSourceFallback: booleanValue(r.allowSourceFallback) };
}
function parseSave(value: unknown): CacheSaveResult {
  const r = objectValue(value);
  return { metadataScope: metadataScopeField(r, ['APP', 'GLOBAL']), sceneCode: textValue(r.sceneCode), policyId: optionalId(r.policyId), policyVersion: longString(r.policyVersion, true),
    savedRevision: longString(r.savedRevision, true), metadataRevisionId: longString(r.metadataRevisionId), appliedRevision: longString(r.appliedRevision, true),
    configurationStatus: enumValue(r.configurationStatus, ['DRAFT', 'APPLIED_LOCALLY', 'PENDING']), failureCode: optionalText(r.failureCode) };
}
