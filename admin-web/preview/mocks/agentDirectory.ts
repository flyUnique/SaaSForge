import { now, type AgentCatalog } from './agentCatalog';
import { impactPage } from './agentSkills';
import type { createAgentCapabilities } from './agentCapabilities';
import type { createAgentRuns } from './agentRuns';
import type { createAgentPolicies } from './agentPolicies';
import type { createAgentStudio } from './agentStudio';
import { advance, contentDigest, keywordMatches, MockFailure, record, type DemoRequest, type Fields } from './runtime';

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
type Reference = { type: string; id: string; status: string; direct: boolean; blocking: boolean; inFlight: boolean };

function page(rows: Fields[], params: URLSearchParams, key: string) {
  const limit = Number(params.get('pageSize') || 20);
  const matches = rows
    .filter((r) => Number(r[key]) > Number(params.get('afterId')))
    .sort((a, b) => Number(a[key]) - Number(b[key]));
  const items = matches.slice(0, limit);
  return { items, nextId: matches.length > limit ? items.at(-1)?.[key] : null };
}
const versionOf = (r: Fields) => r.releaseId ?? r.capabilityVersionId;
export function createAgentDirectory(
  catalog: AgentCatalog,
  resources: ReturnType<typeof createAgentCapabilities>,
  studio: ReturnType<typeof createAgentStudio>,
  runs: ReturnType<typeof createAgentRuns>,
  policies: ReturnType<typeof createAgentPolicies>
) {
  const { capabilities, definitions, skills, next } = catalog;
  const { groups, connections } = resources;
  const receipts = new Map<string, Fields>();
  function collection(kind: string, scope: unknown) {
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
      for (const agent of definitions.filter((a) => a.definition.metadataScope === scope)) {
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
      for (const g of groups.filter((g) => g.metadataScope === scope)) {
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
      for (const s of skills.filter((s) => s.definition.metadataScope === scope)) {
        const d = s.definition;
        add('SKILL', d, d.definitionId, d.skillCode, d.skillName, s.releases, () =>
          skills.splice(skills.indexOf(s), 1)
        );
      }
    if (kind === 'mcp' && scope === 'TENANT')
      for (const c of connections)
        add('MCP', c, c.connectionId, c.connectionCode, c.connectionName, [], () =>
          connections.splice(connections.indexOf(c), 1)
        );
    return entries;
  }

  function referencedReleases({ item, versions }: Resource, version?: Fields) {
    const { resourceType, resourceId } = item;
    const targets = version ? [version] : versions;
    if (resourceType === 'DEFINITION') return new Set(targets.map(versionOf));
    const capabilityIds = new Set(
      (resourceType === 'MCP'
        ? capabilities.filter((c) => c.connectionId === resourceId)
        : resourceType === 'CAPABILITY'
          ? targets
          : []
      ).map(versionOf)
    );
    const skillIds = new Set(resourceType === 'SKILL' ? targets.map(versionOf) : []);
    const depends = (abilities: unknown, bindings: unknown) =>
      (Array.isArray(abilities) && abilities.some((c) => capabilityIds.has(c.capabilityVersionId))) ||
      (Array.isArray(bindings) && bindings.some((s) => skillIds.has(s.skillReleaseId)));
    const releases = skills.flatMap((s) => s.releases);
    let size;
    do {
      size = skillIds.size;
      for (const r of releases) if (depends(r.capabilityDependencies, r.skillDependencies)) skillIds.add(r.releaseId);
    } while (skillIds.size > size);
    return new Set(
      definitions
        .flatMap((a) => a.releases)
        .filter((r) => depends(r.capabilityBindings, r.skillBindings))
        .map(versionOf)
    );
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
    const ids = referencedReleases(owner);
    return {
      activeVersions: String(owner.versions.filter((r) => r.status === 'ACTIVE').length),
      activeAliases: String(
        definitions.flatMap((a) => a.aliases).filter((a) => a.status === 'ACTIVE' && ids.has(a.releaseId)).length
      ),
      inFlightRuns: String(runs.references(ids).filter((r) => r.inFlight).length)
    };
  }
  function dependencies(owner: Resource, version?: Fields) {
    const { item, versions } = owner;
    const { resourceType, resourceId } = item;
    const linked: Reference[] = [];
    function add(type: string, id: unknown, status: unknown, blocking = true, inFlight = false, direct = true) {
      linked.push({ type, id: String(id), status: String(status), direct, blocking, inFlight });
    }
    if (!version) {
      for (const r of versions)
        add(resourceType === 'DEFINITION' ? 'AGENT_RELEASE' : 'AGENT_CAPABILITY_VERSION', versionOf(r), r.status);
    }
    if (resourceType === 'DEFINITION') {
      const agent = catalog.get(String(resourceId));
      for (const a of agent.aliases)
        if (!version || a.releaseId === version.releaseId)
          add('AGENT_ALIAS', a.aliasId, a.status, !version || a.status === 'ACTIVE');
      if (
        agent.draft.persisted &&
        (!version ||
          agent.draft.baseReleaseId === version.releaseId ||
          agent.draft.materializedReleaseId === version.releaseId)
      )
        add('AGENT_DRAFT', agent.draft.draftId, 'DRAFT', !version || version.status === 'STAGED');
    }
    if (resourceType === 'ALIAS' || resourceType === 'DEFINITION') {
      for (const s of studio.schedules)
        if (
          !version &&
          (resourceType === 'ALIAS'
            ? s.definitionId === item.definitionId && s.aliasName === item.code
            : s.definitionId === resourceId)
        )
          add('AGENT_SCHEDULE', s.bindingId, s.plan.status);
    }
    if (resourceType === 'CAPABILITY' && version) {
      const includes = (refs: unknown) =>
        Array.isArray(refs) && refs.some((c) => c.capabilityVersionId === version.capabilityVersionId);
      for (const a of definitions) {
        if (a.draft.persisted && includes((a.draft.content as Fields).capabilityBindings))
          add('AGENT_DRAFT', a.draft.draftId, 'DRAFT', version.status === 'STAGED');
        for (const r of a.releases)
          if (includes(r.capabilityBindings)) add('AGENT_RELEASE', r.releaseId, r.status, r.status === 'ACTIVE');
      }
      for (const s of skills)
        for (const r of s.releases)
          if (includes(r.capabilityDependencies))
            add('AGENT_SKILL_RELEASE', r.releaseId, r.status, r.status === 'ACTIVE');
    }
    if (resourceType === 'MCP')
      for (const r of capabilities.filter((r) => r.connectionId === resourceId))
        add('AGENT_CAPABILITY_VERSION', r.capabilityVersionId, r.status);
    if (version) {
      const scope = resourceType === 'DEFINITION' ? 'AGENT_RELEASE' : 'CAPABILITY';
      for (const p of policies.active())
        if (p.targetScope === scope && p.scopeRefId === versionOf(version)) add('AGENT_POLICY', p.policyId, p.status);
      for (const { run, approval, inFlight } of runs.references(referencedReleases(owner, version))) {
        add(
          'AGENT_RUN',
          run.runId,
          run.status,
          inFlight || version.status === 'STAGED',
          inFlight,
          resourceType === 'DEFINITION'
        );
        if (approval) add('AGENT_APPROVAL', approval.approvalId, approval.status, inFlight, inFlight, false);
      }
    }
    return linked;
  }
  function canEnable(item: Fields) {
    if (item.resourceType !== 'ALIAS') return true;
    const agent = catalog.get(String(item.definitionId));
    return (
      agent.definition.status === 'ACTIVE' &&
      agent.releases.some((r) => r.releaseId === item.releaseId && r.status === 'ACTIVE')
    );
  }
  function allowed(action: string, owner: Resource, version: Fields | undefined, refs: Reference[]) {
    const status = (version ?? owner.item).status;
    if (action === 'DISABLE') return status === 'ACTIVE';
    if (action === 'ENABLE') return status === 'DISABLED' && canEnable(owner.item);
    if (action === 'SECURITY_RETIRE') return status === 'ACTIVE';
    if (refs.some((r) => r.blocking || r.inFlight)) return false;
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
    const key = domain + '/' + kind + '/' + (id === 'operations' ? decodeURIComponent(op) : body.idempotencyKey);
    if (id === 'operations' || receipts.has(key)) return receipts.get(key) ?? null;
    const scope = params.get('metadataScope') ?? body.metadataScope;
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
    const refs = dependencies(owner, version);
    const action =
      op === 'impact'
        ? directory
          ? item.status === 'ACTIVE'
            ? 'DISABLE'
            : 'ENABLE'
          : String(params.get('action'))
        : op.toUpperCase().replace('-', '_');
    const canApply = allowed(action, owner, version, refs);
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
      const impact = { ...target, allowed: canApply, hasOtherImpact: false };
      if (directory)
        return {
          ...impact,
          ...directoryCounts(owner),
          reasonCode: canApply ? null : 'AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE'
        };
      return {
        ...impact,
        ...impactPage(refs, params),
        reasonCode: canApply ? null : refs.length ? 'AGENT_LIFECYCLE_IN_USE' : 'AGENT_LIFECYCLE_STATE_CONFLICT'
      };
    }
    if (method !== 'POST') return;
    if (!canApply || !body.reason) throw new MockFailure('操作条件已变化，请重新检查影响', 409);
    const versionNo = advance(String(subject.versionNo), body.expectedVersionNo);
    const status = operations[action];
    if (action === 'DELETE' || action === 'UNBIND') owner.discard();
    else {
      Object.assign(subject, { versionNo, status, updatedAt: now() });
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
