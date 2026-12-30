import type {
  ArtifactRef,
  EnvironmentBindingCandidate,
  PortableArtifact,
  ReleaseRootInput
} from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import type { TenantContext } from '../../src/shared/api/authTypes';
import { contentDigest, MockFailure, type Fields } from './runtime';

export type Requirement = PortableArtifact['environmentRequirements'][number] & { sourceResourceCode?: string };
export type ReleaseSource = {
  id: string;
  code: string;
  label: string;
  head?: { enabled: boolean; currentPublishedVersionId?: unknown };
  versions: { id: string; revision: string; lifecycle: string }[];
};
export type ReleaseSnapshot = {
  version: string;
  payloadJson: string;
  capabilities?: PortableArtifact['capabilities'];
  requirements?: { kind: string; slot: string; contract: Fields }[];
  dependencies?: ReleaseRootInput[];
};
export type Head = { id: string; versionId?: string; state: string };
export type ResolveVersion = (
  resourceType: string,
  sourceVersion: string,
  resourceCode?: string,
  scope?: string
) => string;
export type PlannedWithdrawal = (resourceType: string, versionId: unknown) => boolean;
export type Publication = (resolve: ResolveVersion) => {
  versionId: string;
  restore: () => void;
  verifyRestore?: (withdraws?: PlannedWithdrawal, committing?: boolean) => void;
};
export type ReleasePort = {
  types: readonly string[];
  canRead?: (scope: string) => boolean;
  sources: (type: string, scope: string, label: string) => ReleaseSource[];
  exportVersion: (root: ReleaseRootInput) => ReleaseSnapshot | Promise<ReleaseSnapshot>;
  sealCandidate?: (ref: ArtifactRef, inputJson: string) => string;
  bindingCandidates?: (requirement: Requirement) => EnvironmentBindingCandidate[] | undefined;
  local: (ref: ArtifactRef, bindings?: Fields[]) => Head | undefined;
  publication: (
    ref: ArtifactRef,
    inputJson: string,
    bindings: Fields[],
    reuseDependencies: boolean,
    candidateId?: string
  ) => Publication | undefined;
};

export const digest = async (value: unknown) => (await contentDigest(value)).slice(7);

// Slot names are local to one version. Only the owner binding is shared across its dependency graph.
export async function requirementsFor(ref: ArtifactRef, snapshot: ReleaseSnapshot): Promise<Requirement[]> {
  const { key, originDomain: origin, version } = ref;
  const suffix = await digest({ source: key, origin, version });
  const requirements: Requirement[] = [];
  for (const { slot, kind, contract } of snapshot.requirements ?? []) {
    const contractJson = JSON.stringify(contract);
    requirements.push({
      kind,
      logicalKey: slot + '.' + suffix,
      contractJson,
      contractDigest: await digest(contractJson)
    });
  }
  if (key.metadataScope === 'TENANT') {
    const contractJson = JSON.stringify({ sourceAppCode: key.appCode, sourceTenantCode: key.tenantCode });
    const contractDigest = await digest(contractJson);
    requirements.push({ kind: 'TENANT', logicalKey: 'owner:tenant:' + contractDigest, contractJson, contractDigest });
  }
  return requirements;
}

export function tenantCandidates(tenant: TenantContext, requirement: Requirement): EnvironmentBindingCandidate[] {
  // The browser demo receives into its own session. A binding cannot switch that session.
  if (tenant.tenantCode !== JSON.parse(requirement.contractJson).sourceTenantCode) return [];
  return [
    {
      value: { kind: 'TENANT', tenantId: tenant.tenantId },
      label: tenant.tenantName ?? tenant.tenantId,
      targetConfigRevision: tenant.tenantVersion
    }
  ];
}

export function releasePorts(resources: ReleasePort[]) {
  const byType = new Map<string, ReleasePort>();
  for (const resource of resources)
    for (const type of resource.types) {
      if (byType.has(type)) throw new MockFailure('重复的发布资源类型 ' + type);
      byType.set(type, resource);
    }
  return byType;
}
