import { dependencyDepths } from './agentDependencies';
import type { AgentCatalog } from './agentCatalog';
import type { createAgentRuns } from './agentRuns';
import type { createAgentPolicies } from './agentPolicies';
import type { Fields } from './runtime';

export type AgentReference = {
  type: string;
  id: string;
  status: string;
  direct: boolean;
  blocking: boolean;
  inFlight: boolean;
};

export function versionReferences(
  catalog: AgentCatalog,
  runs: Pick<ReturnType<typeof createAgentRuns>, 'references'>,
  policies: Pick<ReturnType<typeof createAgentPolicies>, 'active'>,
  version: Fields,
  tenantOnly = false
) {
  const root = version.capabilityVersionId;
  const affected = dependencyDepths(catalog, [], new Set(root == null ? [] : [root]));
  if (version.releaseId != null) affected.agents.set(version.releaseId, 0);
  // A peer checks only its private rows. Shared rows were already counted by the caller.
  const rows = tenantOnly ? catalog.owned('TENANT') : catalog;
  const abandon = version.status === 'STAGED';
  const linked: AgentReference[] = [];
  function add(type: string, id: unknown, status: unknown, direct: boolean, blocking: boolean, inFlight = false) {
    linked.push({ type, id: String(id), status: String(status), direct, blocking, inFlight });
  }
  function derived(type: string, depths: Map<unknown, number>, id: unknown, status: unknown) {
    const distance = depths.get(id);
    if (distance) add(type, id, status, distance === 1, abandon || status === 'ACTIVE');
  }
  for (const c of rows.capabilities)
    derived('AGENT_CAPABILITY', affected.capabilities, c.capabilityVersionId, c.status);
  for (const skill of rows.skills)
    for (const r of skill.releases) derived('AGENT_SKILL_RELEASE', affected.skills, r.releaseId, r.status);
  for (const { releases, aliases, draft } of rows.definitions) {
    for (const r of releases) derived('AGENT_RELEASE', affected.agents, r.releaseId, r.status);
    for (const a of aliases) {
      const distance = affected.agents.get(a.releaseId);
      if (distance !== undefined)
        add('AGENT_ALIAS', a.aliasId, a.status, distance === 0, abandon || a.status === 'ACTIVE');
    }
    if (draft.persisted) {
      const binding = affected.drafts.get(draft.draftId);
      const base = affected.agents.get(draft.baseReleaseId);
      const materialized = affected.agents.get(draft.materializedReleaseId);
      if (binding !== undefined || base !== undefined || materialized !== undefined)
        add('AGENT_DRAFT', draft.draftId, 'DRAFT', binding === 1 || base === 0 || materialized === 0, abandon);
    }
  }
  for (const policy of policies.active()) {
    const depth =
      policy.targetScope === 'AGENT_RELEASE'
        ? affected.agents.get(policy.scopeRefId)
        : policy.targetScope === 'CAPABILITY'
          ? affected.capabilities.get(policy.scopeRefId)
          : undefined;
    if (depth !== undefined) add('AGENT_POLICY', policy.policyId, policy.status, depth === 0, true);
  }
  for (const { run, approval, inFlight, toolCalls } of runs.references(new Set(affected.agents.keys()))) {
    add(
      'AGENT_RUN',
      run.runId,
      run.status,
      affected.agents.get(run.agentReleaseId) === 0,
      abandon || inFlight,
      inFlight
    );
    if (approval) {
      const pending = inFlight && ['PENDING', 'APPROVED'].includes(String(approval.status));
      add('AGENT_APPROVAL', approval.approvalId, approval.status, false, pending, pending);
    }
    for (const tool of toolCalls) {
      const pending = inFlight && ['PROPOSED', 'WAITING_APPROVAL', 'APPROVED'].includes(String(tool.status));
      add(
        'AGENT_TOOL_CALL',
        tool.toolCallId,
        tool.status,
        false,
        pending || tool.status === 'EXECUTING',
        pending || ['EXECUTING', 'UNKNOWN'].includes(String(tool.status))
      );
    }
  }
  return linked.sort(
    (a, b) =>
      Number(b.direct) - Number(a.direct) ||
      a.type.localeCompare(b.type) ||
      a.id.localeCompare(b.id, 'en', { numeric: true })
  );
}
