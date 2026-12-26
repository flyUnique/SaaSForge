import type { AgentCatalog } from './agentCatalog';
import type { Fields } from './runtime';

// Follow frozen release IDs, never the latest version of a same-named skill.
export function skillBindingsAvailable(catalog: AgentCatalog, scope: unknown, bindings: unknown) {
  if (!Array.isArray(bindings) || !bindings.length) return true;
  const releases = new Map(
    catalog.skills
      .filter(
        ({ definition }) => definition.status === 'ACTIVE' && (scope === 'TENANT' || definition.metadataScope === 'APP')
      )
      .flatMap(({ releases }) =>
        releases.filter((row) => row.status === 'ACTIVE').map((row) => [row.releaseId, row] as const)
      )
  );
  const seen = new Set<unknown>();
  const queue = [...bindings];
  while (queue.length) {
    const binding = queue.pop();
    const release = releases.get(binding.skillReleaseId);
    if (!release || (binding.contentHash && binding.contentHash !== release.contentHash)) return false;
    if (seen.has(release.releaseId)) continue;
    seen.add(release.releaseId);
    if (Array.isArray(release.skillDependencies)) queue.push(...release.skillDependencies);
  }
  return true;
}

// Record each affected version once, at the shortest distance from the selected resource.
export function dependencyDepths(catalog: AgentCatalog, skillIds: unknown[], capabilityIds = new Set<unknown>()) {
  const skills = new Map<unknown, number>(skillIds.map((id) => [id, 0]));
  function depth(abilities: unknown, bindings: unknown) {
    if (Array.isArray(abilities) && abilities.some((ref) => capabilityIds.has(ref.capabilityVersionId))) return 1;
    if (!Array.isArray(bindings)) return;
    let result: number | undefined;
    for (const binding of bindings) {
      const parent = skills.get(binding.skillReleaseId);
      if (parent !== undefined && (result === undefined || parent + 1 < result)) result = parent + 1;
    }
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
  return { skills, agents, drafts };
}
