import { historyResult, publicationActions } from './history';
import { cacheSnapshot, createCacheReleases } from './cacheReleases';
import type { PublicationAccess } from './intelligencePublication';
import { advance, MockFailure, nextRevision, record, type DemoRequest } from './runtime';
import type { CachePolicy } from '../../../packages/platform-console/src/entities/cache/types';
import { cacheScenes as scenes, validateCachePolicy } from './cacheScenes';

const now = () => new Date().toISOString();
const workflow = record(scenes, (item) => item.resourceType === 'WORKFLOW_TEMPLATE');

type Change = {
  id: string;
  policy?: CachePolicy;
  wasPublished?: boolean;
  restoredFromRevisionId?: string;
  createdAt: string;
  operation: 'CREATE' | 'UPDATE' | 'DELETE' | 'RESTORE';
};
export type CacheHead = {
  id: string;
  metadataScope: 'GLOBAL' | 'APP';
  appId?: string;
  sceneCode: string;
  changes: Change[];
  draftRevisionId?: string;
  publishedRevisionId?: string;
  versionNo: string;
};

export function createCacheCatalog() {
  let sequence = 7400;
  const next = () => String(++sequence);
  const heads: CacheHead[] = [];
  const runtimeRevisions = new Map<string, string>();
  return (appId: string, canPublish: PublicationAccess) => {
    if (!appId) throw new MockFailure('缺少应用上下文');
    function create(metadataScope: CacheHead['metadataScope'], sceneCode: string) {
      const entry: CacheHead = {
        id: next(),
        metadataScope,
        appId: metadataScope === 'APP' ? appId : undefined,
        sceneCode,
        changes: [],
        versionNo: '0'
      };
      heads.push(entry);
      return entry;
    }
    for (const scope of ['APP', 'GLOBAL'] as const) {
      const key = scope === 'APP' ? appId : scope;
      if (runtimeRevisions.has(key)) continue;
      runtimeRevisions.set(key, '1');
      const initial = create(scope, workflow.code);
      initial.versionNo = '1';
      initial.publishedRevisionId = next();
      initial.changes.push({
        id: initial.publishedRevisionId,
        wasPublished: true,
        createdAt: now(),
        operation: 'CREATE',
        policy: { ...workflow.defaultPolicy, localTtlSeconds: scope === 'APP' ? 30 : 120 }
      });
    }
    const scoped = (scope: string) =>
      heads.filter((entry) => entry.metadataScope === scope && (scope === 'GLOBAL' || entry.appId === appId));
    function publish(entry: CacheHead, revisionId: string | undefined) {
      entry.publishedRevisionId = revisionId;
      if (entry.draftRevisionId === revisionId) entry.draftRevisionId = undefined;
      entry.versionNo = nextRevision(entry.versionNo);
      const key = entry.metadataScope === 'GLOBAL' ? 'GLOBAL' : appId;
      runtimeRevisions.set(key, nextRevision(runtimeRevisions.get(key)!));
      if (revisionId) record(entry.changes, (row) => row.id === revisionId).wasPublished = true;
    }
    const handle = (request: DemoRequest) => {
      const { path, method, params, body } = request;
      const [, area, resource, name, op] = path.split('/');
      const history = area === 'metadata-changes' && resource === 'CACHE_POLICY';
      if (area !== 'cache' && !history) return;
      if (path === '/cache/scenes') return scenes;
      const scope = params.get('metadataScope');
      if (scope !== 'APP' && scope !== 'GLOBAL') throw new MockFailure('缺少作用域');
      if (!canPublish(resource === 'runtime' ? 'cache:runtime:read' : 'cache:policy:read', scope === 'GLOBAL'))
        throw new MockFailure('缺少缓存策略读取权限', 403);
      if (method !== 'GET' && !canPublish('cache:policy:write', scope === 'GLOBAL'))
        throw new MockFailure('缺少缓存策略修改权限', 403);
      if (op === 'restore' && !canPublish('cache:policy:restore', scope === 'GLOBAL'))
        throw new MockFailure('缺少缓存策略恢复权限', 403);
      const key = scope === 'APP' ? appId : scope;
      const appliedRevision = runtimeRevisions.get(key)!;
      const selected = scoped(scope);
      if (resource === 'runtime')
        return {
          clusterStatus: 'UNKNOWN',
          observedNodes: [
            {
              nodeId: 'preview-node',
              current: true,
              observedAt: now(),
              verifiedAt: now(),
              appliedRevision,
              status: 'APPLIED'
            }
          ]
        };
      if (resource === 'policy-publications')
        return selected.map(({ sceneCode, versionNo, draftRevisionId, publishedRevisionId }) => ({
          sceneCode,
          versionNo,
          draftRevisionId,
          publishedRevisionId
        }));
      if (path === '/cache/policies' && method === 'GET')
        return selected.flatMap(({ changes, ...data }) => {
          const last = changes[changes.length - 1];
          const policy =
            changes.find((row) => row.id === data.draftRevisionId)?.policy ??
            changes.find((row) => row.id === data.publishedRevisionId)?.policy;
          if (!policy) return [];
          return [
            {
              ...data,
              policy,
              createdAt: changes[0].createdAt,
              updatedAt: last.createdAt,
              createdBy: '1001',
              updatedBy: '1001'
            }
          ];
        });
      const scene = record(scenes, (item) => item.code === decodeURIComponent(name));
      const current = selected.find((item) => item.sceneCode === scene.code);
      if (history)
        return historyResult(
          request,
          () =>
            current?.changes.map((item, index) => {
              const draft = item.id === current.draftRevisionId;
              const effective = item.id === current.publishedRevisionId;
              return {
                id: item.id,
                versionNo: String(index + 1),
                revisionNo: index + 1,
                effective,
                status: draft ? 'DRAFT' : effective ? 'PUBLISHED' : 'ARCHIVED',
                snapshot: item.policy ? cacheSnapshot(item.policy) : { deleted: true },
                operation: item.operation,
                restoredFromRevisionId: item.restoredFromRevisionId,
                changedAt: item.createdAt,
                canRestore: !!item.policy && index < current.changes.length - 1,
                actions: publicationActions(draft, true),
                apply: () => publish(current, item.id)
              };
            }) ?? [],
          scope === 'APP' ? { scope, appId } : { scope }
        );
      if (
        resource !== 'policies' ||
        !(method === 'PUT' || method === 'DELETE' || (method === 'POST' && op === 'restore'))
      )
        return;
      const versionNo = advance(current?.versionNo ?? '0', params.get('expectedVersion') ?? body.expectedVersion);
      if (method === 'DELETE' && (!current || scope !== 'APP')) throw new MockFailure('请选择应用覆盖策略');
      const source =
        op === 'restore' ? record(current?.changes ?? [], (item) => item.id === body.metadataRevisionId) : undefined;
      const policy = source ? source.policy : (body.policy as CachePolicy | undefined);
      if (!policy && (method !== 'DELETE' || scope !== 'APP')) throw new MockFailure('请选择有效的策略');
      if (policy) validateCachePolicy(scene, policy);
      const head = current ?? create(scope, scene.code);
      const revisionId = next();
      head.changes.push({
        id: revisionId,
        createdAt: now(),
        policy,
        restoredFromRevisionId: source?.id,
        operation: source
          ? 'RESTORE'
          : !policy
            ? 'DELETE'
            : head.changes[head.changes.length - 1]?.policy
              ? 'UPDATE'
              : 'CREATE'
      });
      head.versionNo = versionNo;
      head.draftRevisionId = revisionId;
      return {
        metadataScope: scope,
        sceneCode: head.sceneCode,
        policyId: head.id,
        policyVersion: versionNo,
        savedRevision: versionNo,
        metadataRevisionId: revisionId,
        appliedRevision,
        configurationStatus: 'DRAFT'
      };
    };
    return { handle, releases: createCacheReleases(scoped, next, publish, canPublish) };
  };
}
