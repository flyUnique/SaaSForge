import type {
  ArtifactRef,
  EnvironmentBindingCandidate
} from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import type { AgentCatalog } from './agentCatalog';
import type { createAgentPolicies } from './agentPolicies';
import type { ReleasePort } from './portableResources';
import { MockFailure, record, type Fields } from './runtime';

const type = 'AGENT_POLICY';
const slot = 'agent.policy.target';
const pinned = (scope: unknown) => scope === 'CAPABILITY' || scope === 'AGENT_RELEASE';
const equal = (a: unknown, b: unknown) =>
  canonicalJsonSource(JSON.stringify(a)) === canonicalJsonSource(JSON.stringify(b));

export function createPolicyReleases(
  catalog: AgentCatalog,
  policies: ReturnType<typeof createAgentPolicies>
): ReleasePort {
  const allowed = (action: string, scope: string) =>
    (scope !== 'APP' || catalog.isPlatformAdmin()) && catalog.canPublish('agent:policy:' + action, false);
  const readable = (scope: unknown) =>
    catalog.canPublish(scope === 'AGENT_RELEASE' ? 'agent:definition:read' : 'agent:capability:read', false);
  function requireManage(scope: string) {
    if (!allowed('read', scope) || !allowed('manage', scope)) throw new MockFailure('缺少策略管理权限', 403);
  }
  function targets(targetScope: unknown) {
    if (targetScope === 'AGENT_RELEASE') {
      return catalog.definitions.flatMap(({ definition, releases }) =>
        releases.map((row) => ({
          id: String(row.releaseId),
          scope: definition.metadataScope,
          code: String(definition.code),
          version: Number(row.releaseNo),
          active: definition.status === 'ACTIVE' && row.status === 'ACTIVE',
          revision: [definition.versionNo, row.versionNo, row.releaseId].join(':')
        }))
      );
    }
    return catalog.capabilities.map((row) => {
      const group = catalog.owned(row.metadataScope).groups.find((item) => item.resourceId === row.capabilityId);
      return {
        id: String(row.capabilityVersionId),
        scope: row.metadataScope,
        code: String(row.capabilityCode),
        version: Number(row.capabilityVersion),
        active: group?.status === 'ACTIVE' && row.status === 'ACTIVE',
        revision: [group?.versionNo, row.versionNo, row.capabilityVersionId].join(':')
      };
    });
  }
  function sourceTarget(row: Fields) {
    if (!pinned(row.targetScope)) return;
    return targets(row.targetScope).find((item) => item.id === row.scopeRefId);
  }
  function resourceCode(row: Fields) {
    if (!pinned(row.targetScope)) return String(row.policyCode);
    const target = sourceTarget(row);
    if (target) return [row.policyCode, row.targetScope, target.scope, target.code, target.version].join(':');
  }
  function rows(scope: string) {
    catalog.owned(scope);
    return policies
      .policies()
      .filter((row) => (scope === 'APP' ? row.targetScope === 'APP' : row.targetScope !== 'APP'))
      .sort((a, b) => Number(b.policyVersion) - Number(a.policyVersion));
  }
  const sources: ReleasePort['sources'] = (_, scope) => {
    if (!allowed('read', scope)) return [];
    const groups = new Map<string, Fields[]>();
    for (const row of rows(scope)) {
      if (pinned(row.targetScope) && !readable(row.targetScope)) continue;
      const code = resourceCode(row);
      if (!code) continue;
      const group = groups.get(code) ?? [];
      group.push(row);
      groups.set(code, group);
    }
    return Array.from(groups, ([code, history]) => ({
      id: String(history[0].policyId),
      code,
      label: code,
      versions: history.map((row) => ({
        id: String(row.policyId),
        revision: String(row.policyVersion),
        lifecycle: String(row.status)
      }))
    }));
  };
  const exportVersion: ReleasePort['exportVersion'] = ({
    resourceCode: code,
    metadataScope: scope,
    localVersionId: id
  }) => {
    requireManage(scope);
    const row = record(rows(scope), (item) => item.policyId === id && resourceCode(item) === code);
    const target = sourceTarget(row);
    if (target && !readable(row.targetScope)) throw new MockFailure('缺少策略目标读取权限', 403);
    const requirements = target
      ? [
          {
            kind: row.targetScope === 'CAPABILITY' ? 'AGENT_CAPABILITY' : 'AGENT_RELEASE',
            slot,
            contract: {
              schemaVersion: 1,
              targetKind: row.targetScope,
              logicalCode: target.code,
              sourceVersion: target.version
            }
          }
        ]
      : [];
    return {
      version: String(row.policyVersion),
      requirements,
      payloadJson: JSON.stringify({
        code: row.policyCode,
        scope: row.targetScope,
        enabled: true,
        targetLogicalKey: target ? slot : null,
        content: row.content
      })
    };
  };
  const bindingCandidates: NonNullable<ReleasePort['bindingCandidates']> = ({ kind, contractJson }) => {
    if (kind !== 'AGENT_CAPABILITY' && kind !== 'AGENT_RELEASE') return;
    const { targetKind, logicalCode } = JSON.parse(contractJson);
    if (!targetKind || !logicalCode) return;
    if (!allowed('read', 'TENANT') || !readable(targetKind)) return [];
    const matches = targets(targetKind).filter((target) => target.code === logicalCode);
    const scope = matches.some((target) => target.scope === 'TENANT') ? 'TENANT' : 'APP';
    const owner =
      scope === 'TENANT'
        ? { scope: 'TENANT' as const, appId: catalog.app.appId, tenantId: catalog.tenantId }
        : { scope: 'APP' as const, appId: catalog.app.appId, tenantId: null };
    return matches
      .filter((target) => target.scope === scope && target.active)
      .map(
        (target): EnvironmentBindingCandidate => ({
          label: target.code + ' / ' + target.version,
          targetConfigRevision: target.revision,
          value: { kind, owner, code: target.code, version: String(target.version) }
        })
      );
  };
  function inspect({ key }: ArtifactRef, bindings?: Fields[]) {
    const [policyCode, scope = key.metadataScope, sourceScope, sourceCode, sourceVersion] = key.resourceCode.split(':');
    const kind = scope === 'CAPABILITY' ? 'AGENT_CAPABILITY' : 'AGENT_RELEASE';
    const binding = bindings?.find((item) => item.kind === kind);
    const target = pinned(scope)
      ? record(
          targets(scope),
          (item) =>
            item.scope === (binding ? (binding.owner as Fields).scope : sourceScope) &&
            item.code === sourceCode &&
            item.version === Number(binding?.version ?? sourceVersion)
        )
      : undefined;
    const history = rows(key.metadataScope).filter(
      (row) => row.policyCode === policyCode && row.targetScope === scope && row.scopeRefId === target?.id
    );
    return { scope, target, binding, history, current: history.find((item) => item.status === 'ACTIVE') };
  }
  const local: ReleasePort['local'] = (ref, bindings) => {
    const { history, current, target } = inspect(ref, bindings);
    if (!history.length) return;
    return {
      id: String((current ?? history[0]).policyId),
      versionId: current && String(current.policyId),
      state: JSON.stringify({
        enabled: !!current,
        selected: current?.policyId,
        versionNo: current?.versionNo,
        latest: history[0].policyId,
        target: target && [target.id, target.revision, target.active]
      })
    };
  };
  const publication: ReleasePort['publication'] = (ref, input, bindings) => {
    requireManage(ref.key.metadataScope);
    const { scope, current, target, binding } = inspect(ref, bindings);
    const proposed = JSON.parse(input);
    if (
      proposed.code !== 'RUNTIME' ||
      scope !== proposed.scope ||
      Boolean(target) !== Boolean(proposed.targetLogicalKey)
    )
      throw new MockFailure('策略标识已变化', 409);
    const check = () => {
      requireManage(ref.key.metadataScope);
      if (
        target &&
        (!readable(scope) ||
          binding?.code !== target.code ||
          !targets(scope).some((item) => item.id === target.id && item.active))
      )
        throw new MockFailure('策略目标版本已变化，请重新绑定', 409);
    };
    check();
    if (current && equal(current.content, proposed.content)) return;
    const publish = (content: Fields, expectedVersion: unknown) =>
      policies.update(scope, target?.id, { ...content, expectedVersion });
    return () => {
      const installed = publish(proposed.content, current?.versionNo ?? '0');
      return {
        versionId: installed.policyId,
        verifyRestore: check,
        restore() {
          if (current) publish(current.content as Fields, installed.versionNo);
          else policies.retire(installed);
        }
      };
    };
  };
  return { types: [type], sources, exportVersion, bindingCandidates, local, publication };
}
