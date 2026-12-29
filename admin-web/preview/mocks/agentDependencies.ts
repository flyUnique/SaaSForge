import type { AgentCatalog } from './agentCatalog';
import type { Fields } from './runtime';

// Check the entire frozen compensation chain, including the exact MCP connection.
// During re-enable only the selected parent may still be disabled.
export function capabilityBindingsAvailable(
  catalog: AgentCatalog,
  scope: unknown,
  bindings: unknown,
  enabling?: unknown
) {
  if (!Array.isArray(bindings) || !bindings.length) return true;
  const versions = new Map(catalog.capabilities.map((row) => [row.capabilityVersionId, row]));
  const seen = new Set<unknown>();
  for (const binding of bindings) {
    let id: unknown = binding.capabilityVersionId;
    if (id == null) return false;
    while (id != null && !seen.has(id)) {
      const row = versions.get(id);
      if (!row || row.status !== 'ACTIVE' || (scope !== 'TENANT' && row.metadataScope !== 'APP')) return false;
      if (row.disabled && (enabling == null || row.capabilityId !== enabling)) return false;
      if (row.executionTarget === 'MCP') {
        const mcp = (row.inputSchema as Fields)?.['x-saasforge-mcp'] as Fields | undefined;
        if (
          scope !== 'TENANT' ||
          !mcp ||
          !catalog.connections.some(
            (c) =>
              c.status === 'ACTIVE' && c.connectionId === mcp.connectionId && c.connectionCode === mcp.connectionCode
          )
        )
          return false;
      }
      seen.add(id);
      id = row.compensationCapabilityVersionId;
    }
  }
  return true;
}

// Follow frozen release IDs, never the latest version of a same-named skill.
export function skillBindingsAvailable(catalog: AgentCatalog, scope: unknown, bindings: unknown, enabling?: unknown) {
  if (!Array.isArray(bindings) || !bindings.length) return true;
  const releases = new Map(
    catalog.skills
      .filter(
        ({ definition }) =>
          (definition.status === 'ACTIVE' || (enabling != null && definition.definitionId === enabling)) &&
          (scope === 'TENANT' || definition.metadataScope === 'APP')
      )
      .flatMap(({ releases, contents }) =>
        releases
          .filter((row) => row.status === 'ACTIVE')
          .map(
            (row) => [row.releaseId, { row, resourceRefs: contents.get(String(row.releaseId))?.resourceRefs }] as const
          )
      )
  );
  const seen = new Set<unknown>();
  const queue = [...bindings];
  while (queue.length) {
    const binding = queue.pop();
    const entry = releases.get(binding.skillReleaseId);
    const release = entry?.row;
    if (!release || (binding.contentHash && binding.contentHash !== release.contentHash)) return false;
    if (seen.has(release.releaseId)) continue;
    if (!capabilityBindingsAvailable(catalog, scope, release.capabilityDependencies)) return false;
    if (
      scope === 'TENANT' &&
      Array.isArray(entry?.resourceRefs) &&
      entry.resourceRefs.some(
        (ref) =>
          ref.connectionCode != null &&
          !catalog.connections.some((c) => c.connectionCode === ref.connectionCode && c.status === 'ACTIVE')
      )
    )
      return false;
    seen.add(release.releaseId);
    if (Array.isArray(release.skillDependencies)) queue.push(...release.skillDependencies);
  }
  return true;
}

export function agentBindingsAvailable(catalog: AgentCatalog, scope: unknown, release: Fields) {
  return (
    capabilityBindingsAvailable(catalog, scope, release.capabilityBindings) &&
    skillBindingsAvailable(catalog, scope, release.skillBindings)
  );
}

// Record each affected version once, at the shortest distance from the selected resource.
export function dependencyDepths(catalog: AgentCatalog, skillIds: unknown[], capabilityIds = new Set<unknown>()) {
  const capabilities = new Map<unknown, number>(Array.from(capabilityIds, (id) => [id, 0]));
  if (capabilities.size) {
    const dependents = new Map<unknown, unknown[]>();
    for (const row of catalog.capabilities) {
      const target = row.compensationCapabilityVersionId;
      if (target == null) continue;
      const children = dependents.get(target) ?? [];
      children.push(row.capabilityVersionId);
      dependents.set(target, children);
    }
    // Map traversal visits newly discovered versions in breadth-first order.
    for (const [target, distance] of capabilities)
      for (const id of dependents.get(target) ?? []) if (!capabilities.has(id)) capabilities.set(id, distance + 1);
  }
  const skills = new Map<unknown, number>(skillIds.map((id) => [id, 0]));
  function depth(abilities: unknown, bindings: unknown) {
    let result: number | undefined;
    function include(parent: number | undefined) {
      if (parent !== undefined && (result === undefined || parent + 1 < result)) result = parent + 1;
    }
    if (Array.isArray(abilities)) for (const ref of abilities) include(capabilities.get(ref.capabilityVersionId));
    if (Array.isArray(bindings)) for (const ref of bindings) include(skills.get(ref.skillReleaseId));
    return result;
  }
  const releases = catalog.skills.flatMap((s) => s.releases);
  let changed;
  do {
    changed = false;
    for (const item of releases) {
      const distance = depth(item.capabilityDependencies, item.skillDependencies);
      if (distance !== undefined && distance < (skills.get(item.releaseId) ?? Infinity)) {
        skills.set(item.releaseId, distance);
        changed = true;
      }
    }
  } while (changed);
  const agents = new Map<unknown, number>();
  const drafts = new Map<unknown, number>();
  for (const { releases, draft } of catalog.definitions) {
    for (const release of releases) {
      const distance = depth(release.capabilityBindings, release.skillBindings);
      if (distance !== undefined) agents.set(release.releaseId, distance);
    }
    if (draft.persisted) {
      const content = draft.content as Fields;
      const distance = depth(content.capabilityBindings, content.skillBindings);
      if (distance !== undefined) drafts.set(draft.draftId, distance);
    }
  }
  return { capabilities, skills, agents, drafts };
}
