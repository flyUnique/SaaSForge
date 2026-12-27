import { parseRouteReference } from '../../../packages/platform-console/src/shared/api/metadataRoutingApi';
import type { ArtifactRef } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import type {
  RouteObservation,
  RoutePolicyInput,
  RouteRevision
} from '../../../packages/platform-console/src/entities/metadata-change/routingTypes';
import { createReportRouteSelection } from './reportRouteSelection';
import type { createReleaseCatalog } from './releaseCatalog';
import { advance, MockFailure, nextRevision, pageOf, record, type DemoRequest } from './runtime';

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
  const route = catalog.reportRoute(identity, environmentCode);
  const { history } = route;
  const selector = createReportRouteSelection(route, tenantId, catalog);
  const descriptor = {
    resourceType,
    label: 'Report',
    fixedSupported: true,
    scopes: ['APP'],
    bucketDimensions: ['tenant'],
    dimensions: [{ key: 'tenant', label: '租户', type: 'STRING', operators: ['EQ', 'IN'] }]
  };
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
    const { active, paused } = route;
    const versionNo = current?.revision ?? '0';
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
    if (action === 'observe') return observe(body.revision);
    if (action === 'explain') {
      const fixed = body.mode === 'FIXED';
      const policyRevision = fixed ? null : (active?.revision ?? null);
      return selector
        .explain(fixed ? parseRouteReference(body.reference) : null)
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
    append(item);
    return null;
  }

  function append(item: RouteRevision) {
    history.unshift(item);
    if (item.action === 'NATIVE_CURRENT') {
      route.active = null;
      route.paused = false;
      return;
    }
    if (['ACTIVATE', 'ROLLBACK', 'WITHDRAW_CANDIDATES'].includes(item.action)) route.active = item;
    if (item.action !== 'SAVE') route.paused = item.action === 'PAUSE';
    installation.pendingPublicationRevision = item.action === 'SAVE';
    installation.publicationStatus = route.paused ? 'PAUSED' : route.active ? 'ROUTE_ACTIVE' : 'PENDING_ACTIVATION';
  }

  function observe(revision: unknown): RouteObservation {
    const { active, paused } = route;
    const versionNo = history[0]?.revision ?? '0';
    const selected = record(history, (row) => row.revision === revision);
    const baseline = selected.policy;
    if (!baseline?.health || !['ACTIVATE', 'ROLLBACK'].includes(selected.action)) {
      throw new MockFailure('请选择已激活且配置了健康观测的修订');
    }
    const health = baseline.health;
    const elapsed = Date.now() - Date.parse(selected.changedAt);
    const windowComplete = elapsed >= health.windowSeconds * 1000;
    // Local fixture replaces only the observation port. The revision's thresholds still decide the outcome.
    const hasTraffic = elapsed > 0 && baseline.rules.some((rule) => rule.candidates.length > 0);
    const samples = hasTraffic ? 48 : 0;
    const failures = hasTraffic ? 1 : 0;
    const summary = { sampleCount: String(samples), failureCount: String(failures), windowComplete };
    if (active?.revision !== revision) return { ...summary, outcome: 'SUPERSEDED' };
    if (paused) return { ...summary, outcome: 'PAUSED' };
    if (BigInt(samples) < BigInt(health.minimumSamples)) {
      return { ...summary, outcome: windowComplete ? 'INSUFFICIENT_SAMPLES' : 'WAIT' };
    }
    if (Math.floor((failures * 10000) / samples) <= health.maximumFailureBasisPoints) {
      return { ...summary, outcome: windowComplete ? 'HEALTHY' : 'WAIT' };
    }
    const current = history[0];
    const withdraw = health.automaticRollback && baseline.stableVersion !== null && current.revision === revision;
    append({
      revision: advance(versionNo, versionNo),
      action: withdraw ? 'WITHDRAW_CANDIDATES' : 'PAUSE',
      policy: withdraw ? { ...baseline, rules: [], health: null } : current.policy,
      changedBy: null,
      changedAt: new Date().toISOString(),
      executionReference: 'observe-' + selected.revision,
      reason: 'Health threshold exceeded'
    });
    return { ...summary, outcome: withdraw ? 'ROLLED_BACK' : 'PAUSED' };
  }
  return {
    handle,
    target,
    resourceId,
    status: () => (route.active ? (route.paused ? 'PAUSED' : 'ACTIVE') : null),
    seal: () => {
      const reference = parseRouteReference(target().candidate);
      catalog.sealReport(resourceCode, source.version, versionId);
      route.preparations.set(versionId, JSON.stringify(reference));
    },
    nativeCurrent: ({
      applicationId,
      appliedAt,
      appliedBy
    }: {
      applicationId: string;
      appliedAt: string;
      appliedBy: string;
    }) =>
      append({
        action: 'NATIVE_CURRENT',
        revision: nextRevision(history[0]?.revision ?? '0'),
        policy: null,
        reason: 'Native application',
        changedAt: appliedAt,
        changedBy: appliedBy,
        executionReference: 'metadata-application:' + applicationId
      }),
    revision: () => ({ identity, versionNo: history[0]?.revision ?? '0' })
  };
}
