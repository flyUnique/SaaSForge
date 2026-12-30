import type { CachePolicy } from '../../../packages/platform-console/src/entities/cache/types';
import type { ArtifactRef } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import type { CacheHead } from './cache';
import { cacheScenes, validateCachePolicy } from './cacheScenes';
import type { PublicationAccess } from './intelligencePublication';
import type { ReleasePort } from './portableResources';
import { canonicalChecksum, MockFailure, record, type Fields } from './runtime';

const type = 'CACHE_POLICY';
export function cacheSnapshot({ localTtlSeconds, redisTtlSeconds, negativeTtlSeconds, ...rest }: CachePolicy): Fields {
  return {
    ...rest,
    maximumWeightBytes: Number(rest.maximumWeightBytes),
    localTtlMs: localTtlSeconds * 1000,
    redisTtlMs: redisTtlSeconds * 1000,
    negativeTtlMs: negativeTtlSeconds * 1000
  };
}

export function createCacheReleases(
  scoped: (scope: string) => CacheHead[],
  next: () => string,
  publish: (entry: CacheHead, id?: string) => void,
  canPublish: PublicationAccess
): ReleasePort {
  const can = (scope: string, action: string) => canPublish('cache:policy:' + action, scope === 'GLOBAL');
  const canRead = (scope: string) => (scope === 'APP' || scope === 'GLOBAL') && can(scope, 'read');
  const sources: ReleasePort['sources'] = (_, scope) => {
    if (!canRead(scope)) return [];
    return scoped(scope)
      .filter((head) => selected(head))
      .map((head) => ({
        id: head.id,
        code: head.sceneCode,
        label: head.sceneCode,
        versions: head.changes.flatMap((change, i) =>
          change.wasPublished && change.policy
            ? [
                {
                  id: change.id,
                  revision: String(i + 1),
                  lifecycle: head.publishedRevisionId === change.id ? 'PUBLISHED' : 'ARCHIVED'
                }
              ]
            : []
        )
      }));
  };
  const sceneByCode = (code: string) => record(cacheScenes, (scene) => scene.code === code);
  const find = (scope: string, code: string) => record(scoped(scope), (head) => head.sceneCode === code);
  const selected = (head?: CacheHead) => head?.changes.find((c) => c.id === head.publishedRevisionId)?.policy;
  const exportVersion: ReleasePort['exportVersion'] = async (root) => {
    const { resourceCode: code, metadataScope: scope, localVersionId } = root;
    if (!canRead(scope) || !can(scope, 'write')) throw new MockFailure('缺少缓存策略权限', 403);
    const head = find(scope, code);
    const item = record(head.changes, (row) => row.id === localVersionId && row.wasPublished === true);
    if (!item.policy) throw new MockFailure('不能打包已删除的缓存策略', 409);
    const scene = sceneByCode(code);
    validateCachePolicy(scene, item.policy);
    // NativeMetadataContentDefinition uses the second codec, MetadataContentCache the first.
    const codecVersion = scene.resourceType ? 2 : 1;
    const contract = {
      code,
      codecVersion,
      modes: [...scene.allowedModes].sort(),
      allowNegative: scene.allowNegative,
      maximumTtlMs: scene.maximumTtlSeconds * 1000,
      maximumEntries: scene.maximumEntries,
      maximumWeightBytes: Number(scene.maximumWeightBytes),
      maximumEntryBytes: scene.maximumEntryBytes,
      defaultPolicy: cacheSnapshot(scene.defaultPolicy),
      exactReadOnlyContent: scene.exactReadOnlyContent
    };
    return {
      version: String(head.changes.indexOf(item) + 1),
      payloadJson: JSON.stringify(cacheSnapshot(item.policy)),
      capabilities: [
        {
          kind: 'CACHE_SCENE',
          code,
          contractVersion: String(codecVersion),
          contractDigest: await canonicalChecksum(contract)
        }
      ]
    };
  };
  function local({ key }: ArtifactRef) {
    const { metadataScope: scope, resourceCode: code } = key;
    if (!canRead(scope)) throw new MockFailure('缺少缓存策略读取权限', 403);
    const head = find(scope, code);
    const global = scope === 'APP' ? scoped('GLOBAL').find((item) => item.sceneCode === code) : undefined;
    const effective = selected(head) ?? selected(global) ?? sceneByCode(code).defaultPolicy;
    return {
      id: head.id,
      versionId: head.publishedRevisionId,
      state: JSON.stringify({
        ...cacheSnapshot(effective),
        revision: head.versionNo,
        selected: head.publishedRevisionId,
        draft: head.draftRevisionId
      })
    };
  }
  const publication: ReleasePort['publication'] = ({ key }, input) => {
    const { metadataScope: scope, resourceCode: code } = key;
    if (!can(scope, 'write')) throw new MockFailure('缺少缓存策略修改权限', 403);
    const head = find(scope, code),
      previous = head.publishedRevisionId,
      current = selected(head);
    const { localTtlMs, redisTtlMs, negativeTtlMs, ...rest } = JSON.parse(input);
    const policy: CachePolicy = {
      ...rest,
      maximumWeightBytes: String(rest.maximumWeightBytes),
      localTtlSeconds: localTtlMs / 1000,
      redisTtlSeconds: redisTtlMs / 1000,
      negativeTtlSeconds: negativeTtlMs / 1000
    };
    validateCachePolicy(sceneByCode(code), policy);
    if (current && canonicalJsonSource(JSON.stringify(cacheSnapshot(current))) === canonicalJsonSource(input)) return;
    return () => {
      const versionId = next();
      head.changes.push({
        id: versionId,
        createdAt: new Date().toISOString(),
        operation: head.changes.at(-1)?.policy ? 'UPDATE' : 'CREATE',
        policy
      });
      publish(head, versionId);
      return {
        versionId,
        verifyRestore() {
          if (!can(scope, 'write') || !can(scope, 'restore')) throw new MockFailure('缺少缓存策略恢复权限', 403);
          if (current) validateCachePolicy(sceneByCode(code), current);
        },
        restore: () => publish(head, previous)
      };
    };
  };
  return { types: [type], canRead, sources, exportVersion, local, publication };
}
