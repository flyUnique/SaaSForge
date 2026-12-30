import type { ReleaseRootInput } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import type { AgentCatalog } from './agentCatalog';
import type { ResolveVersion } from './portableResources';
import { MockFailure, record, type Fields } from './runtime';

type Reference = {
  resourceType: 'AGENT_SKILL_RELEASE' | 'AGENT_CAPABILITY';
  resourceCode: string;
  metadataScope: 'APP' | 'TENANT';
  version: string;
};
export type AgentReferences = { skills: Reference[]; capabilities: Reference[] };

export function agentReleaseReferences(catalog: AgentCatalog) {
  const skillEntries = () =>
    catalog.skills.flatMap(({ definition, releases }) => releases.map((row) => ({ definition, row })));
  function references(skillRefs: Fields[], capabilityRefs: Fields[]): AgentReferences {
    const skills = skillRefs.map(({ skillReleaseId }): Reference => {
      const { definition, row } = record(skillEntries(), (item) => item.row.releaseId === skillReleaseId);
      return {
        resourceType: 'AGENT_SKILL_RELEASE',
        resourceCode: String(definition.skillCode),
        metadataScope: definition.metadataScope === 'APP' ? 'APP' : 'TENANT',
        version: String(row.releaseNo)
      };
    });
    const capabilities = capabilityRefs.map(({ capabilityVersionId }): Reference => {
      const row = record(catalog.capabilities, (item) => item.capabilityVersionId === capabilityVersionId);
      return {
        resourceType: 'AGENT_CAPABILITY',
        resourceCode: String(row.capabilityCode),
        metadataScope: row.metadataScope === 'APP' ? 'APP' : 'TENANT',
        version: String(row.capabilityVersion)
      };
    });
    return { skills, capabilities };
  }
  function dependencies(root: ReleaseRootInput, refs: AgentReferences): ReleaseRootInput[] {
    return [...refs.skills, ...refs.capabilities].map(({ metadataScope, resourceType, resourceCode, version }) => {
      if (metadataScope === 'TENANT' && root.metadataScope !== 'TENANT')
        throw new MockFailure('应用发布不能引用租户私有版本', 409);
      const owner = catalog.owned(metadataScope);
      let id;
      if (resourceType === 'AGENT_SKILL_RELEASE') {
        const item = record(
          owner.skills,
          (skill) => skill.definition.skillCode === resourceCode && skill.definition.status === 'ACTIVE'
        );
        id = record(item.releases, (row) => String(row.releaseNo) === version && row.status === 'ACTIVE').releaseId;
      } else
        id = record(
          owner.capabilities,
          (row) =>
            row.capabilityCode === resourceCode &&
            String(row.capabilityVersion) === version &&
            row.status === 'ACTIVE' &&
            !row.disabled
        ).capabilityVersionId;
      return {
        ...root,
        metadataScope,
        resourceType,
        resourceCode,
        localVersionId: String(id),
        tenantCode: metadataScope === 'TENANT' ? root.tenantCode : undefined
      };
    });
  }
  // Ordinals are local to a resource. Distinct skills commonly share release number 1.
  function native(refs: AgentReferences, resolve: ResolveVersion) {
    const id = (ref: Reference) => resolve(ref.resourceType, ref.version, ref.resourceCode, ref.metadataScope);
    const skills = refs.skills.map((ref) => {
      const skillReleaseId = id(ref);
      const { row, definition } = record(skillEntries(), (entry) => entry.row.releaseId === skillReleaseId);
      return { skillReleaseId, skillCode: definition.skillCode, releaseNo: row.releaseNo };
    });
    const capabilities = refs.capabilities.map((ref) => {
      const capabilityVersionId = id(ref);
      const row = record(catalog.capabilities, (item) => item.capabilityVersionId === capabilityVersionId);
      return { capabilityVersionId, capabilityCode: row.capabilityCode, capabilityVersion: row.capabilityVersion };
    });
    return { skills, capabilities };
  }
  return { references, dependencies, native };
}
