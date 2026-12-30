import { cursorPage, now, type AgentCatalog } from './agentCatalog';
import { historyResult } from './history';
import { advance, MockFailure, record, type DemoRequest, type Fields } from './runtime';

const limits = {
  executionEnabled: true,
  maxModelTurns: '20',
  maxToolCalls: '40',
  maxWriteActions: '5',
  maxWallClockMillis: '3600000',
  maxInputTokens: '48000',
  maxOutputTokens: '8192',
  maxOutputBytes: '1048576',
  minimumRiskLevel: 'READ_ONLY',
  minimumApprovalMode: 'NONE'
};

function policySnapshot(row: Fields) {
  const { targetScope, scopeRefId, policyCode } = row;
  const content = row.content as Fields;
  return {
    targetScope,
    scopeRefId: scopeRefId ?? null,
    policyCode,
    ...Object.fromEntries(
      Object.keys(limits).map((key) => [key, key.startsWith('max') ? Number(content[key]) : content[key]])
    )
  };
}

export function createAgentPolicies(catalog: AgentCatalog) {
  const { app, next, tenantId, isPlatformAdmin } = catalog;
  const platform = {
    platform: true,
    policyCode: 'RUNTIME',
    policyVersion: 1,
    status: 'ACTIVE',
    content: limits,
    versionNo: '1',
    createdAt: now()
  };
  const tenantPolicies: Fields[] = [];
  const policies = () => [...app.policies, ...tenantPolicies];
  const requireAppAdmin = () => {
    if (!isPlatformAdmin()) throw new MockFailure('应用策略需要平台管理员权限', 403);
  };
  const usage: Fields[] = [];
  function log(
    definitionId: string,
    runId: string,
    amount: number,
    unit = 'MODEL_TURN',
    capability?: { code: string; version: number }
  ) {
    usage.push({
      definitionId,
      runId,
      capability,
      usageCode: unit.toLowerCase(),
      budgetUnit: unit,
      amount,
      time: Date.now()
    });
  }
  function summary(params: URLSearchParams) {
    const totals = new Map<string, Fields>();
    for (const item of usage) {
      const capability = item.capability as Fields | undefined;
      const { definitionId, usageCode, budgetUnit } = item;
      if (params.has('definitionId') && params.get('definitionId') !== definitionId) continue;
      if (params.has('capabilityCode') && params.get('capabilityCode') !== capability?.code) continue;
      if (params.has('capabilityVersion') && params.get('capabilityVersion') !== String(capability?.version)) continue;
      if (
        Number(item.time) < Date.parse(params.get('occurredFromInclusive') ?? '') ||
        Number(item.time) >= Date.parse(params.get('occurredToExclusive') ?? '')
      )
        continue;
      const key = [definitionId, usageCode, capability?.code, capability?.version].join(':');
      const previous = totals.get(key);
      totals.set(key, {
        definitionId,
        capability,
        usageCode,
        budgetUnit,
        totalAmount: String(Number(previous?.totalAmount ?? 0) + Number(item.amount)),
        entryCount: String(Number(previous?.entryCount ?? 0) + 1)
      });
    }
    return { rows: [...totals.values()].slice(0, Number(params.get('limit') ?? 100)) };
  }
  const active = () => policies().filter((p) => p.status === 'ACTIVE');
  function retire(policy: Fields, retiredAt = now()) {
    Object.assign(policy, { status: 'RETIRED', retiredBy: '1001', retiredAt });
  }
  function update(targetScope: string, scopeRefId: string | undefined, body: Fields) {
    if (
      (targetScope === 'AGENT_RELEASE' &&
        !catalog.definitions.some(({ releases }) => releases.some((row) => row.releaseId === scopeRefId))) ||
      (targetScope === 'CAPABILITY' && !catalog.capabilities.some((row) => row.capabilityVersionId === scopeRefId))
    )
      throw new MockFailure('策略目标不存在或不可见', 404, 'AGENT_METADATA_NOT_FOUND');
    const previous = active().find((p) => p.targetScope === targetScope && p.scopeRefId === scopeRefId);
    const { expectedVersion, ...content } = body;
    const versionNo = advance(String(previous?.versionNo ?? '0'), expectedVersion, 'AGENT_POLICY_CONFLICT');
    for (const key of Object.keys(limits).filter((k) => k.startsWith('max')) as (keyof typeof limits)[]) {
      if (!Number.isInteger(Number(content[key])) || Number(content[key]) <= 0)
        throw new MockFailure('限额必须是正整数');
      if (Number(content[key]) > Number(limits[key])) throw new MockFailure('超出平台硬策略限制');
      content[key] = String(content[key]);
    }
    const createdAt = now();
    const history = policies().filter((item) => item.targetScope === targetScope && item.scopeRefId === scopeRefId);
    if (previous) retire(previous, createdAt);
    const policy = {
      policyId: next(),
      platform: false,
      targetScope,
      scopeRefId,
      policyCode: 'RUNTIME',
      policyVersion: history.reduce((max, row) => Math.max(max, Number(row.policyVersion)), 0) + 1,
      status: 'ACTIVE',
      content,
      versionNo,
      createdAt,
      createdBy: '1001',
      activatedAt: createdAt,
      activatedBy: '1001'
    };
    (targetScope === 'APP' ? app.policies : tenantPolicies).push(policy);
    return policy;
  }
  if (!app.policies.length)
    update('APP', undefined, { ...limits, maxToolCalls: '24', maxModelTurns: '12', expectedVersion: '0' });
  function handle(request: DemoRequest) {
    const { path, params, method, body } = request;
    const [, resource, scope, ref] = path.split('/');
    if (resource === 'agent-usage') return summary(params);
    if (resource === 'metadata-changes' && scope === 'AGENT_POLICY') {
      const key = decodeURIComponent(ref);
      const shared = key.startsWith('APP:');
      if (shared) requireAppAdmin();
      return historyResult(
        request,
        () =>
          (shared ? app.policies : tenantPolicies)
            .filter((p) => [p.targetScope, p.scopeRefId, p.policyCode].filter(Boolean).join(':') === key)
            .map((p) => ({
              id: String(p.policyId),
              native: true,
              versionNo: p.policyId + ':' + p.versionNo,
              revisionNo: Number(p.policyVersion),
              status: String(p.status),
              effective: p.status === 'ACTIVE',
              changedAt: String(p.retiredAt ?? p.activatedAt),
              changedBy: String(p.retiredBy ?? p.activatedBy),
              snapshot: policySnapshot(p),
              actions: [
                {
                  action: 'PUBLISH',
                  label: '发布新策略版本',
                  available: false,
                  reason: '策略由治理编辑器保存时即时发布；请编辑当前策略发布新版本，历史版本不能重新激活'
                }
              ]
            })),
        shared ? { scope: 'APP', appId: app.appId } : { scope: 'TENANT', tenantId, appId: app.appId }
      );
    }
    if (resource !== 'agent-policies') return;
    if (scope === 'platform') return platform;
    const filters = params.getAll('scope');
    if (scope === 'APP' || filters.includes('APP')) requireAppAdmin();
    if (!scope)
      return cursorPage(
        active().filter(
          (p) =>
            (p.targetScope !== 'APP' || isPlatformAdmin()) &&
            (!filters.length || filters.includes(String(p.targetScope)))
        ),
        params,
        'policyId'
      );
    if (method === 'GET') return record(active(), (p) => p.targetScope === scope && p.scopeRefId === ref);
    return update(scope, ref, body);
  }
  function enabled(releaseId: string) {
    return !active().some(
      (p) =>
        (p.targetScope === 'TENANT' ||
          p.targetScope === 'APP' ||
          (p.targetScope === 'AGENT_RELEASE' && p.scopeRefId === releaseId)) &&
        !(p.content as Fields).executionEnabled
    );
  }
  return { handle, log, enabled, active, policies, update, retire };
}
