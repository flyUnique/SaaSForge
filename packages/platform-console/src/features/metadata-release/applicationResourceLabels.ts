import type { ApplicationItem, ApplicationResourceKey } from '../../shared/api/metadataApplicationApi';
import { metadataResourceIdentity } from '../../shared/api/metadataOwnerContract';
import { releaseDisplayCode, releaseResourceLabel } from './releaseResourceAdapters';

type DisplayResource = ApplicationResourceKey & Pick<ApplicationItem, 'action' | 'installedVersionId'>;

/** Count distinct owners, not pinned versions, across the entire release including later pages. */
export function applicationResourceLabels(resources: readonly DisplayResource[]) {
  const types = new Map<string, Map<string, number>>();
  const seen = new Set<string>();
  for (const item of resources) {
    const id = metadataResourceIdentity(item);
    if (seen.has(id)) continue;
    seen.add(id);
    const code = releaseDisplayCode(item);
    const counts = types.get(code) ?? new Map<string, number>();
    counts.set(item.resourceType, (counts.get(item.resourceType) ?? 0) + 1);
    types.set(code, counts);
  }
  return ({ resourceCode, resourceType, owner, action, installedVersionId }: DisplayResource, includeType = true) => {
    const label = releaseDisplayCode({ resourceType, resourceCode });
    const counts = types.get(label);
    const sharedType = (counts?.get(resourceType) ?? 0) > 1;
    const parts: string[] = [];
    if (includeType && (sharedType || (counts && counts.size > 1))) parts.push(releaseResourceLabel(resourceType));
    if (sharedType) {
      parts.push(owner.scope === 'GLOBAL' ? '全局' : `应用 ${owner.appId}`);
      if (owner.scope === 'TENANT') parts.push(`租户 ${owner.tenantId}`);
    }
    if (action === 'PUBLISH_PINNED' || action === 'REUSE_PINNED') {
      parts.push(installedVersionId ? `依赖版本 ${installedVersionId}` : '依赖版本');
    }
    return parts.length ? `${label}（${parts.join(' · ')}）` : label;
  };
}
