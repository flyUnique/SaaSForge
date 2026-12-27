import type {
  RouteCondition,
  RoutePolicyInput,
  RouteRevision,
  RouteVersionReference
} from '../../../packages/platform-console/src/entities/metadata-change/routingTypes';
import type { createReleaseCatalog } from './releaseCatalog';
import { parseRouteReference } from '../../../packages/platform-console/src/shared/api/metadataRoutingApi';
import { checksum, MockFailure } from './runtime';

export type ReportRouteIdentity = {
  scope: string;
  appId: string | null;
  tenantId: string | null;
  resourceType: string;
  resourceKey: string;
};
type Catalog = Pick<ReturnType<typeof createReleaseCatalog>, 'currentReport' | 'activeTenants'>;
type Selection = { reference: RouteVersionReference; reason: string; bucket?: number; ruleKey?: string };

export type ReportRouteState = {
  identity: ReportRouteIdentity;
  environment: string;
  preparations: Map<string, string>;
  history: RouteRevision[];
  active: RouteRevision | null;
  paused: boolean;
};

export function reportRouteManaged(state: ReportRouteState) {
  return !!state.active || (state.history.length > 0 && state.history[0].action !== 'NATIVE_CURRENT');
}

export async function resolveReportRoute(state: ReportRouteState, tenantId: string) {
  if (!state.active?.policy) throw new MockFailure('当前没有已生效的发布规则');
  return select(state.active.policy, state.identity, tenantId, state.environment, state.paused);
}

function matches(condition: RouteCondition, tenantId: string): boolean {
  if (condition.kind === 'ALL') return condition.children.every((child) => matches(child, tenantId));
  if (condition.kind === 'ANY') return condition.children.some((child) => matches(child, tenantId));
  return condition.values.includes(tenantId);
}

async function select(
  policy: RoutePolicyInput,
  identity: ReportRouteIdentity,
  tenantId: string,
  environment: string,
  paused: boolean
): Promise<Selection> {
  function stable(reason: string, bucket?: number, ruleKey?: string) {
    if (!policy.stableVersion) throw new MockFailure('当前上下文没有可用的稳定版本');
    return { reference: policy.stableVersion, reason, bucket, ruleKey };
  }
  if (paused) return stable('PAUSED_STABLE');
  if (policy.excluded && matches(policy.excluded, tenantId)) return stable('EXCLUDED');
  // StableBucket uses the first unsigned 64 bits of the canonical tuple. Revisions and weights stay out.
  const { scope, appId, tenantId: owner, resourceType, resourceKey } = identity;
  const key =
    'MetadataIdentity[scope=' +
    scope +
    ', appId=' +
    appId +
    ', tenantId=' +
    owner +
    ', resourceType=' +
    resourceType +
    ', resourceKey=' +
    resourceKey +
    ']';
  const tuple = [environment, key, tenantId, resourceType, resourceKey, policy.bucketDimension, tenantId, policy.salt];
  const hash = await checksum(new TextEncoder().encode(JSON.stringify(tuple)).buffer);
  const bucket = Number(BigInt('0x' + hash.slice(0, 16)) % 10000n);
  for (const rule of policy.rules) {
    if (rule.condition && !matches(rule.condition, tenantId)) continue;
    let end = 0;
    for (const candidate of rule.candidates) {
      end += candidate.basisPoints;
      if (bucket < end) return { reference: candidate.reference, ruleKey: rule.key, reason: 'CANDIDATE', bucket };
    }
    return stable('RULE_REMAINDER', bucket, rule.key);
  }
  return stable('STABLE', bucket);
}

export function createReportRouteSelection(state: ReportRouteState, tenantId: string, catalog: Catalog) {
  const { identity } = state;
  function revision(reference: RouteVersionReference, publishing: boolean) {
    if (reference.origin === 'PREPARED') {
      if (state.preparations.get(reference.version) !== JSON.stringify(parseRouteReference(reference)))
        throw new MockFailure('安装候选版本不属于当前报表');
      return reference.preparation.candidate.revision.value;
    }
    const report = catalog.currentReport(identity.resourceKey);
    const version = report?.versions.find((item) => item.id === reference.version);
    if (
      !report ||
      !version ||
      (publishing && (!report.head.enabled || report.head.currentPublishedVersionId !== reference.version))
    )
      throw new MockFailure('该报表版本不可用');
    return version.revision;
  }

  function validate(policy: RoutePolicyInput) {
    if (policy.bucketDimension !== 'tenant') throw new MockFailure('报表只支持按租户分桶');
    const tenants = new Set(catalog.activeTenants());
    let nodes = 0;
    function validateCondition(value: RouteCondition | null, depth = 1) {
      if (!value) return;
      if (++nodes > 64 || depth > 4) throw new MockFailure('条件过多或嵌套层级超限');
      if (value.kind !== 'PREDICATE') {
        if (!value.children.length) throw new MockFailure('条件分组不能为空');
        value.children.forEach((child) => validateCondition(child, depth + 1));
        return;
      }
      if (
        value.dimension !== 'tenant' ||
        !value.values.length ||
        !(value.operator === 'IN' || (value.operator === 'EQ' && value.values.length === 1)) ||
        value.values.some((id) => !tenants.has(id))
      )
        throw new MockFailure('请选择当前应用已启用的租户');
    }
    validateCondition(policy.excluded);
    if (policy.stableVersion) revision(policy.stableVersion, true);
    const keys = new Set<string>();
    for (const rule of policy.rules) {
      if (keys.has(rule.key)) throw new MockFailure('规则标识重复');
      keys.add(rule.key);
      validateCondition(rule.condition);
      const versions = new Set<string>();
      let total = 0;
      for (const candidate of rule.candidates) {
        const ref = candidate.reference;
        if (versions.has(ref.origin + ':' + ref.version)) throw new MockFailure('候选版本重复');
        versions.add(ref.origin + ':' + ref.version);
        revision(ref, true);
        total += candidate.basisPoints;
      }
      if (total > 10000 || (!policy.stableVersion && (!rule.condition || total !== 10000)))
        throw new MockFailure('无稳定版本时须指定受众并分配全部流量');
    }
  }

  async function explain(fixed: RouteVersionReference | null) {
    let result: Selection;
    if (fixed) result = { reference: fixed, reason: 'FIXED' };
    else if (reportRouteManaged(state)) result = await resolveReportRoute(state, tenantId);
    else {
      const report = catalog.currentReport(identity.resourceKey);
      if (!report?.head.enabled || !report.head.currentPublishedVersionId)
        throw new MockFailure('当前没有已生效的发布规则');
      result = {
        reference: { origin: 'NATIVE', version: report.head.currentPublishedVersionId, preparation: null },
        reason: 'NATIVE_CURRENT'
      };
    }
    return { ...result, contentRevision: revision(result.reference, false) };
  }
  return { validate, explain };
}
