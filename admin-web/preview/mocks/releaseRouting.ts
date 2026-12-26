import { parseRouteReference } from '../../../packages/platform-console/src/shared/api/metadataRoutingApi';
import type { ArtifactRef } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import type {
  RoutePolicyInput,
  RouteRevision
} from '../../../packages/platform-console/src/entities/metadata-change/routingTypes';
import { createReportRouteSelection } from './reportRouteSelection';
import type { createReleaseCatalog } from './releaseCatalog';
import { advance, MockFailure, pageOf, record, type DemoRequest } from './runtime';

type Installation = {
  installationId: string;
  planRevision: string;
  pendingPublicationRevision: boolean;
  publicationStatus: string;
};
type Report = {
  resourceType: string;
  resourceCode: string;
  resourceId: string;
  versionId: string;
  source: ArtifactRef;
  owner: { scope: string; appId: string | null; tenantId: string | null };
  contentDigest: string;
};

export function createReleaseRouting(
  installation: Installation,
  report: Report,
  tenantId: string,
  catalog: ReturnType<typeof createReleaseCatalog>
) {
  const { resourceType, resourceCode, owner, resourceId, versionId, source, contentDigest } = report;
  const identity = { ...owner, resourceType, resourceKey: resourceCode };
  const environmentCode = 'test';
  const selector = createReportRouteSelection(identity, tenantId, environmentCode, versionId, catalog);
  const descriptor = {
    resourceType,
    label: 'Report',
    fixedSupported: true,
    scopes: ['APP'],
    bucketDimensions: ['tenant'],
    dimensions: [{ key: 'tenant', label: '租户', type: 'STRING', operators: ['EQ', 'IN'] }]
  };
  const history: RouteRevision[] = [];
  let versionNo = '0',
    paused = false,
    active: RouteRevision | null = null;
  function target() {
    const material = {
      owner,
      source,
      installationId: installation.installationId,
      planRevision: installation.planRevision,
      materialId: versionId,
      materialDigest: contentDigest
    };
    const candidate = { ...material, resourceId, versionId, revision: { kind: 'COUNTER', value: '1' }, contentDigest };
    return {
      identity,
      candidate: {
        origin: 'PREPARED',
        version: versionId,
        preparation: { ...material, candidate, mode: 'NATIVE_CANDIDATE' }
      }
    };
  }
  function handle({ path, method, params, body }: DemoRequest) {
    const [, , type, key, action] = path.split('/');
    if (
      type !== resourceType ||
      decodeURIComponent(key) !== resourceCode ||
      params.get('metadataScope') !== source.key.metadataScope
    )
      return;
    const current = history[0];
    if (action === 'revisions') return pageOf(history, params);
    if (method === 'GET')
      return {
        descriptor,
        policy: current
          ? {
              id: resourceId,
              identity,
              environmentCode,
              current,
              active,
              currentRevision: current.revision,
              activeRevision: active?.revision ?? null,
              versionNo,
              paused
            }
          : null
      };
    if (action === 'observe')
      return { sampleCount: '48', failureCount: '0', windowComplete: true, outcome: paused ? 'PAUSED' : 'HEALTHY' };
    if (action === 'explain') {
      const fixed = body.mode === 'FIXED';
      const policyRevision = fixed ? null : (active?.revision ?? null);
      return selector
        .explain(fixed ? parseRouteReference(body.reference) : null, Boolean(current), active, paused)
        .then(({ reference, contentRevision, ruleKey, reason, bucket }) => ({
          identity,
          mode: body.mode,
          version: {
            reference,
            contentRevision,
            digest: contentDigest,
            dependencies: [],
            admissionRevisions: {},
            expectedResourceStates: {}
          },
          policyRevision,
          ruleKey: ruleKey ?? null,
          reason,
          bucket: bucket ?? null
        }));
    }
    const next = advance(versionNo, body.expectedVersion);
    const change =
      !action || action === 'full-audience'
        ? 'SAVE'
        : action === 'activate'
          ? 'ACTIVATE'
          : action === 'pause'
            ? 'PAUSE'
            : 'ROLLBACK';
    let policy = current?.policy;
    if (!action) policy = body.policy as RoutePolicyInput;
    if (action === 'full-audience')
      policy = {
        stableVersion: body.stableVersion,
        bucketDimension: body.dimension,
        salt: body.salt,
        excluded: null,
        rules: [
          {
            key: 'full-audience',
            condition: {
              kind: 'PREDICATE',
              dimension: 'tenant',
              operator: 'IN',
              children: [],
              values: catalog.activeTenants()
            },
            candidates: [{ reference: body.candidate, basisPoints: 10000 }]
          }
        ],
        health: body.health
      } as RoutePolicyInput;
    if (action === 'rollback') policy = record(history, (item) => item.revision === body.targetRevision).policy;
    if (!policy) throw new MockFailure('请先保存发布规则');
    if (change === 'PAUSE') {
      if (!active) throw new MockFailure('请先激活发布规则');
    } else {
      if (
        current?.policy &&
        (current.policy.salt !== policy.salt || current.policy.bucketDimension !== policy.bucketDimension)
      )
        throw new MockFailure('分桶方式不能修改');
      selector.validate(policy);
    }
    const item: RouteRevision = {
      policy,
      action: change,
      changedBy: '1001',
      changedAt: new Date().toISOString(),
      reason: String(body.reason),
      executionReference: null,
      revision: next
    };
    history.unshift(item);
    versionNo = next;
    if (change === 'ACTIVATE' || change === 'ROLLBACK') active = item;
    if (change !== 'SAVE') paused = change === 'PAUSE';
    installation.pendingPublicationRevision = change === 'SAVE';
    installation.publicationStatus = paused ? 'PAUSED' : active ? 'ROUTE_ACTIVE' : 'PENDING_ACTIVATION';
    return null;
  }
  return {
    handle,
    target,
    resourceId,
    status: () => (active ? (paused ? 'PAUSED' : 'ACTIVE') : null),
    revision: () => ({ identity, versionNo })
  };
}
