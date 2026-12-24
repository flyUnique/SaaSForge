import { historyResult, publicationActions } from './history';
import { advance, MockFailure, record, type DemoRequest, type Fields } from './runtime';
import type { CachePolicy } from '../../../packages/platform-console/src/entities/cache/types';

const now = () => new Date().toISOString();
const defaultPolicy: CachePolicy = {
  mode: 'LOCAL',
  localTtlSeconds: 60,
  redisTtlSeconds: 300,
  negativeTtlSeconds: 0,
  maximumEntries: 1000,
  maximumWeightBytes: '10485760',
  maximumEntryBytes: 65536,
  allowSourceFallback: true
};
const scenes = [
  ['workflow-template', '工作流模板正文', 'WORKFLOW_TEMPLATE'],
  ['report', '报表正文', 'REPORT'],
  ['history', '元数据历史正文']
].map(([code, displayName, resourceType]) => ({
  code,
  displayName,
  resourceType,
  exactReadOnlyContent: true,
  defaultPolicy,
  allowedModes: ['OFF', 'LOCAL', 'REDIS', 'TIERED'],
  maximumTtlSeconds: 3600,
  maximumEntries: 10000,
  maximumWeightBytes: '104857600',
  maximumEntryBytes: 1048576,
  allowNegative: true,
  redisAvailable: true
}));

type Change = {
  id: string;
  policy?: CachePolicy;
  createdAt: string;
  operation: 'CREATE' | 'UPDATE' | 'DELETE' | 'RESTORE';
};
type Head = {
  id: string;
  metadataScope: 'GLOBAL' | 'APP';
  appId?: string;
  sceneCode: string;
  changes: Change[];
  draftRevisionId?: string;
  publishedRevisionId?: string;
  versionNo: string;
};
function snapshot({ localTtlSeconds, redisTtlSeconds, negativeTtlSeconds, ...rest }: CachePolicy): Fields {
  return {
    ...rest,
    localTtlMs: localTtlSeconds * 1000,
    redisTtlMs: redisTtlSeconds * 1000,
    negativeTtlMs: negativeTtlSeconds * 1000
  };
}

export function createCache() {
  let sequence = 7400;
  const next = () => String(++sequence);
  const heads: Head[] = [];
  let appliedRevision = '1';
  function create(metadataScope: Head['metadataScope'], sceneCode: string) {
    const entry: Head = {
      id: next(),
      metadataScope,
      appId: metadataScope === 'APP' ? '10' : undefined,
      sceneCode,
      changes: [],
      versionNo: '0'
    };
    heads.push(entry);
    return entry;
  }
  for (const scope of ['APP', 'GLOBAL'] as const) {
    const initial = create(scope, scenes[0].code);
    initial.versionNo = '1';
    initial.publishedRevisionId = next();
    initial.changes.push({
      id: initial.publishedRevisionId,
      createdAt: now(),
      operation: 'CREATE',
      policy: { ...defaultPolicy, localTtlSeconds: scope === 'APP' ? 30 : 120 }
    });
  }
  return (request: DemoRequest) => {
    const { path, method, params, body } = request;
    const [, area, resource, name, op] = path.split('/');
    const history = area === 'metadata-changes' && resource === 'CACHE_POLICY';
    if (area !== 'cache' && !history) return;
    if (path === '/cache/scenes') return scenes;
    const scope = params.get('metadataScope');
    if (scope !== 'APP' && scope !== 'GLOBAL') throw new MockFailure('缺少作用域');
    const selected = heads.filter((entry) => entry.metadataScope === scope);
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
        if (!last?.policy && !data.draftRevisionId) return [];
        return [
          {
            ...data,
            policy:
              last?.policy ?? changes.find((item) => item.id === data.publishedRevisionId)?.policy ?? defaultPolicy,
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
              snapshot: item.policy ? snapshot(item.policy) : { deleted: true },
              operation: item.operation,
              changedAt: item.createdAt,
              canRestore: !!item.policy && index < current.changes.length - 1,
              actions: publicationActions(draft, true),
              apply: () => {
                current.publishedRevisionId = item.id;
                current.draftRevisionId = undefined;
                appliedRevision = String(Number(appliedRevision) + 1);
              }
            };
          }) ?? [],
        scope === 'APP' ? { scope, appId: '10' } : { scope }
      );
    if (
      resource !== 'policies' ||
      !(method === 'PUT' || method === 'DELETE' || (method === 'POST' && op === 'restore'))
    )
      return;
    const versionNo = advance(current?.versionNo ?? '0', params.get('expectedVersion') ?? body.expectedVersion);
    const head = current ?? create(scope, scene.code);
    const policy =
      op === 'restore'
        ? record(head.changes, (item) => item.id === body.metadataRevisionId).policy
        : (body.policy as CachePolicy | undefined);
    if (!policy && (method !== 'DELETE' || scope !== 'APP')) throw new MockFailure('请选择有效的策略');
    const revisionId = next();
    head.changes.push({
      id: revisionId,
      createdAt: now(),
      policy,
      operation: op === 'restore' ? 'RESTORE' : !policy ? 'DELETE' : current ? 'UPDATE' : 'CREATE'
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
}
