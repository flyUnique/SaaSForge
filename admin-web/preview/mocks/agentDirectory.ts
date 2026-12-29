import {
  agentBindingsAvailable,
  capabilityBindingsAvailable,
  dependencyDepths,
  skillBindingsAvailable
} from './agentDependencies';
import { versionReferences, type AgentReference } from './agentVersionImpacts';
import { agentOperationKey, now, requireAgentReceipt, type AgentCatalog } from './agentCatalog';
import { impactPage } from './agentSkills';
import type { createAgentCapabilities } from './agentCapabilities';
import type { createAgentRuns } from './agentRuns';
import type { createAgentPolicies } from './agentPolicies';
import {
  advance,
  contentDigest,
  keywordMatches,
  MockFailure,
  record,
  rowsAfterId,
  type DemoRequest,
  type Fields
} from './runtime';

const operations: Record<string, string> = {
  ENABLE: 'ACTIVE',
  DISABLE: 'DISABLED',
  UNBIND: 'UNBOUND',
  DELETE: 'DELETED',
  RETIRE: 'RETIRED',
  SECURITY_RETIRE: 'RETIRED',
  ABANDON: 'ABANDONED'
};
type Resource = { source: Fields; item: Fields; versions: Fields[]; discard: () => void };

function page(rows: Fields[], params: URLSearchParams, key: string) {
  const limit = Number(params.get('pageSize') || 20);
  const matches = rowsAfterId(rows, key, params.get('afterId'));
  const items = matches.slice(0, limit);
  return { items, nextId: matches.length > limit ? items.at(-1)?.[key] : null };
}
const versionOf = (r: Fields) => r.releaseId ?? r.capabilityVersionId;
export function createAgentDirectory(
  catalog: AgentCatalog,
  resources: ReturnType<typeof createAgentCapabilities>,
  runs: ReturnType<typeof createAgentRuns>,
  policies: ReturnType<typeof createAgentPolicies>,
  blocksSkill: (id: unknown, abandon: boolean) => boolean
) {
  const { owned, next } = catalog;
  const { connections } = resources;
  const receipts = new Map<string, Fields>();
  function collection(kind: string, scope: unknown) {
    const { definitions, skills, capabilities, groups } = owned(scope);
    const entries: Resource[] = [];
    function add(
      resourceType: string,
      source: Fields,
      resourceId: unknown,
      code: unknown,
      name: unknown,
      versions: Fields[],
      discard: () => void,
      extra: Fields = {}
    ) {
      const { status, versionNo } = source;
      const item = { resourceType, metadataScope: scope, resourceId, code, name, status, versionNo, ...extra };
      entries.push({ source, item, versions, discard });
    }
    if (kind === 'definitions' || kind === 'aliases') {
      for (const agent of definitions) {
        const { definition: d, aliases, releases } = agent;
        if (kind === 'definitions') {
          add('DEFINITION', d, d.definitionId, d.code, d.name, releases, () =>
            definitions.splice(definitions.indexOf(agent), 1)
          );
        } else
          for (const a of aliases) {
            add('ALIAS', a, a.aliasId, a.aliasCode, d.name, [], () => aliases.splice(aliases.indexOf(a), 1), {
              definitionId: d.definitionId,
              releaseId: a.releaseId
            });
          }
      }
    }
    if (kind === 'capabilities')
      for (const g of groups) {
        add(
          'CAPABILITY',
          g,
          g.resourceId,
          g.code,
          g.name,
          capabilities.filter((r) => r.capabilityId === g.resourceId),
          () => groups.splice(groups.indexOf(g), 1)
        );
      }
    if (kind === 'skills')
      for (const s of skills) {
        const d = s.definition;
        add('SKILL', d, d.definitionId, d.skillCode, d.skillName, s.releases, () =>
          skills.splice(skills.indexOf(s), 1)
        );
      }
    if (kind === 'mcp' && scope === 'TENANT')
      for (const c of connections)
        add('MCP', c, c.connectionId, c.connectionCode, c.connectionName, [], () => resources.removeConnection(c));
    return entries;
  }

  function referencedReleases({ resourceType, resourceId }: Fields, targets: Fields[]) {
    if (resourceType === 'DEFINITION') return new Set(targets.map(versionOf));
    const capabilityIds = new Set(
      (resourceType === 'MCP'
        ? catalog.capabilities.filter((c) => c.connectionId === resourceId)
        : resourceType === 'CAPABILITY'
          ? targets
          : []
      ).map(versionOf)
    );
    const skillIds = resourceType === 'SKILL' ? targets.map(versionOf) : [];
    return new Set(dependencyDepths(catalog, skillIds, capabilityIds).agents.keys());
  }
  function directoryCounts(owner: Resource) {
    if (owner.item.resourceType === 'ALIAS')
      return {
        activeAliases: '0',
        inFlightRuns: '0',
        activeVersions: String(
          catalog
            .get(String(owner.item.definitionId))
            .releases.filter((r) => r.releaseId === owner.item.releaseId && r.status === 'ACTIVE').length
        )
      };
    const ids = referencedReleases(owner.item, owner.versions);
    return {
      activeVersions: String(owner.versions.filter((r) => r.status === 'ACTIVE').length),
      activeAliases: String(
        catalog.definitions.flatMap((a) => a.aliases).filter((a) => a.status === 'ACTIVE' && ids.has(a.releaseId))
          .length
      ),
      inFlightRuns: String(runs.references(ids).filter((r) => r.inFlight).length)
    };
  }
  function dependencies({ item, versions }: Resource, version?: Fields) {
    if (version) return versionReferences(catalog, runs, policies, version);
    const { resourceType, resourceId } = item;
    const linked: AgentReference[] = [];
    function add(type: string, id: unknown, status: unknown) {
      linked.push({ type, id: String(id), status: String(status), direct: true, blocking: true, inFlight: false });
    }
    for (const r of versions)
      add(resourceType === 'DEFINITION' ? 'AGENT_RELEASE' : 'AGENT_CAPABILITY', versionOf(r), r.status);
    if (resourceType === 'DEFINITION') {
      const agent = catalog.get(String(resourceId));
      for (const a of agent.aliases) add('AGENT_ALIAS', a.aliasId, a.status);
      if (agent.draft.persisted) add('AGENT_DRAFT', agent.draft.draftId, 'DRAFT');
    }
    if (resourceType === 'MCP')
      for (const r of catalog.capabilities.filter((r) => r.connectionId === resourceId))
        add('AGENT_CAPABILITY', r.capabilityVersionId, r.status);
    return linked;
  }

  catalog.app.impacts.set(catalog.tenantId, {
    skill: blocksSkill,
    version(version) {
      const refs = versionReferences(catalog, runs, policies, version, true);
      return { hidden: refs.length > 0, blocked: refs.some((r) => r.blocking) };
    },
    directory(item, versions) {
      if (item.resourceType === 'ALIAS') return false;
      const ids = referencedReleases(item, versions);
      return (
        runs.references(ids).some((r) => r.inFlight) ||
        owned('TENANT').definitions.some((a) =>
          a.aliases.some((alias) => alias.status === 'ACTIVE' && ids.has(alias.releaseId))
        )
      );
    }
  });
  function otherImpacts(owner: Resource, directory: boolean, version?: Fields) {
    const { item, versions } = owner;
    let hidden = false;
    let blocked = false;
    if (item.metadataScope === 'APP') {
      for (const [tenantId, check] of catalog.app.impacts) {
        if (tenantId === catalog.tenantId) continue;
        if (directory) hidden ||= check.directory(item, versions);
        else if (version) {
          const impact = check.version(version);
          hidden ||= impact.hidden;
          blocked ||= impact.blocked;
        }
      }
    }
    return { hidden, blocked };
  }
  function hasSchedule(item: Fields) {
    if (item.resourceType === 'ALIAS')
      return catalog.get(String(item.definitionId)).scheduledAliases.has(String(item.code));
    return item.resourceType === 'DEFINITION' && catalog.get(String(item.resourceId)).scheduledAliases.size > 0;
  }
  function canEnable({ item, versions }: Resource) {
    const { resourceType, resourceId, metadataScope } = item;
    if (resourceType === 'ALIAS') {
      const agent = catalog.get(String(item.definitionId));
      const release = agent.releases.find((row) => row.releaseId === item.releaseId && row.status === 'ACTIVE');
      return (
        agent.definition.status === 'ACTIVE' && !!release && agentBindingsAvailable(catalog, metadataScope, release)
      );
    }
    const active = versions.filter((row) => row.status === 'ACTIVE');
    if (resourceType === 'DEFINITION')
      return active.every((row) => agentBindingsAvailable(catalog, metadataScope, row));
    if (resourceType === 'CAPABILITY') return capabilityBindingsAvailable(catalog, metadataScope, active, resourceId);
    if (resourceType === 'SKILL')
      return skillBindingsAvailable(
        catalog,
        metadataScope,
        active.map((row) => ({ skillReleaseId: row.releaseId })),
        resourceId
      );
    return resourceType === 'MCP';
  }
  function allowed(action: string, owner: Resource, version: Fields | undefined, blocked: boolean) {
    const status = (version ?? owner.item).status;
    if (action === 'DISABLE') return status === 'ACTIVE';
    if (action === 'ENABLE') return status === 'DISABLED' && canEnable(owner);
    if (action === 'SECURITY_RETIRE') return status === 'ACTIVE';
    if (blocked) return false;
    return (
      (action === 'ABANDON' && status === 'STAGED') ||
      (action === 'RETIRE' && status === 'ACTIVE') ||
      (['DELETE', 'UNBIND'].includes(action) && status === 'DISABLED')
    );
  }
  async function versionsPage(versions: Fields[], params: URLSearchParams) {
    const rows = await Promise.all(
      versions.map(async (v) => {
        const hash = String(v.contentHash ?? '').replace(/^sha256:/, '');
        const contentHash = /^[a-f0-9]{64}$/.test(hash)
          ? hash
          : (await contentDigest(v.content ?? v.capabilityCode)).slice(7);
        return {
          versionId: versionOf(v),
          versionNo: v.versionNo,
          status: v.status,
          version: v.releaseNo ?? v.capabilityVersion,
          executionTarget: v.executionTarget,
          contentHash
        };
      })
    );
    return page(rows, params, 'versionId');
  }
  function handle({ path, params, method, body }: DemoRequest) {
    const [, domain, kind, id, op] = path.split('/');
    const directory = domain === 'agent-directories';
    if (!directory && domain !== 'agent-lifecycle') return;
    const scope = params.get('metadataScope') ?? body.metadataScope;
    const key = agentOperationKey(
      scope,
      id === 'operations' ? decodeURIComponent(op) : body.idempotencyKey,
      domain,
      kind
    );
    const receipt = receipts.get(key);
    if (id === 'operations')
      return requireAgentReceipt(
        receipt,
        directory ? 'AGENT_DIRECTORY_OPERATION_NOT_FOUND' : 'AGENT_LIFECYCLE_OPERATION_NOT_FOUND'
      );
    if (receipt) return receipt;
    const rows = collection(kind, scope);
    if (!id)
      return page(
        rows.map((r) => r.item).filter((r) => keywordMatches(params, [String(r.code), String(r.name)])),
        params,
        'resourceId'
      );
    const owner = record(rows, (r) => r.item.resourceId === id);
    const { versions, item, source } = owner;
    if (op === 'versions') return versionsPage(versions, params);
    const versionId = params.get('versionId') ?? body.versionId;
    const version = versionId ? record(versions, (v) => versionOf(v) === versionId) : undefined;
    const refs = directory ? [] : dependencies(owner, version);
    const scheduled = !directory && !version && hasSchedule(item);
    const action =
      op === 'impact'
        ? directory
          ? item.status === 'ACTIVE'
            ? 'DISABLE'
            : 'ENABLE'
          : String(params.get('action'))
        : op.toUpperCase().replace('-', '_');
    const other = otherImpacts(owner, directory, version);
    const blocked = scheduled || other.blocked || refs.some((r) => r.blocking);
    const canApply = allowed(action, owner, version, blocked);
    const subject = version ?? source;
    const target = {
      ...item,
      versionId,
      action,
      version: version?.releaseNo ?? version?.capabilityVersion,
      status: subject.status,
      versionNo: subject.versionNo
    };
    if (method === 'GET' && op === 'impact') {
      const impact = { ...target, allowed: canApply, hasOtherImpact: scheduled || other.hidden };
      if (directory)
        return {
          ...impact,
          ...directoryCounts(owner),
          reasonCode: canApply ? null : 'AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE'
        };
      return {
        ...impact,
        ...impactPage(refs, params),
        reasonCode: canApply ? null : blocked ? 'AGENT_LIFECYCLE_IN_USE' : 'AGENT_LIFECYCLE_STATE_CONFLICT'
      };
    }
    if (method !== 'POST') return;
    if (!canApply || !body.reason) throw new MockFailure('操作条件已变化，请重新检查影响', 409);
    const versionNo = advance(String(subject.versionNo), body.expectedVersionNo);
    const status = operations[action];
    if (action === 'DELETE' || action === 'UNBIND') owner.discard();
    else {
      const updatedAt = now();
      Object.assign(subject, { versionNo, status, updatedAt });
      if (status === 'RETIRED') Object.assign(subject, { retiredAt: updatedAt, retiredBy: '1001' });
      if (status === 'ABANDONED') Object.assign(subject, { abandonedAt: updatedAt, abandonedById: '1001' });
      if (directory && kind === 'capabilities')
        versions.forEach((r) => {
          r.disabled = status === 'DISABLED';
        });
      if (directory && kind === 'mcp') subject.discoveryCurrent = false;
      if (directory && kind === 'definitions')
        Object.assign(subject, { studioAvailable: status === 'ACTIVE', previewAvailable: status === 'ACTIVE' });
    }
    const result = {
      ...target,
      status,
      versionNo,
      operationId: next(),
      idempotencyKey: body.idempotencyKey,
      occurredAt: now()
    };
    receipts.set(key, result);
    return result;
  }
  return handle;
}
