import type { EnvironmentBindingCandidate } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import type { PublicationAccess } from './intelligencePublication';
import type { ReleaseSnapshot, Requirement } from './portableResources';
import { MockFailure, record, type Fields } from './runtime';
import { effectiveGrant } from './signing';

const slots = [
  {
    category: 'entity',
    group: 'entities',
    catalog: 'entities',
    id: 'signingEntityId',
    kind: 'SIGNING_ENTITY',
    field: 'jurisdiction'
  },
  {
    category: 'signer',
    group: 'signers',
    catalog: 'authorizations',
    id: 'signingAuthorizationId',
    kind: 'SIGNING_SIGNER',
    field: 'capacity'
  },
  { category: 'seal', group: 'seals', catalog: 'seals', id: 'sealProfileId', kind: 'SIGNING_SEAL', field: 'purpose' }
] as const;
type Options = Record<(typeof slots)[number]['group'], Fields[]>;
type Directory = Record<string, Fields[]>;

// Transport the purpose and option order. Signing identity IDs are local to each App.
export function signingRequirements(source: Options, directory: Directory) {
  const options: Options = { entities: [], signers: [], seals: [] };
  const requirements: NonNullable<ReleaseSnapshot['requirements']> = [];
  for (const { group, category, catalog, id, kind, field } of slots) {
    source[group].forEach((entry, index) => {
      const logicalKey = 'signing.' + category + '.' + index;
      const item = record(directory[catalog], (row) => row.id === entry[id]);
      requirements.push({ kind, slot: logicalKey, contract: { schemaVersion: 1, [field]: item[field] } });
      options[group].push({ logicalKey, defaultOption: entry.defaultOption });
    });
  }
  return { requirements, options };
}

export function resolveSigningOptions(source: Options, bindings: Fields[], next: () => string) {
  const result: Options = { entities: [], signers: [], seals: [] };
  let index = 0;
  for (const { group, category, id, kind } of slots) {
    result[group] = source[group].map((entry, position) => {
      const value = bindings[index++];
      if (value?.kind !== kind || !value.resourceId || entry.logicalKey !== 'signing.' + category + '.' + position)
        throw new MockFailure('合同的签署选项与绑定不一致', 409);
      return { id: next(), [id]: value.resourceId, defaultOption: entry.defaultOption };
    });
  }
  if (index !== bindings.length) throw new MockFailure('签署资源绑定数量不正确', 409);
  return result;
}

export function signingCandidates(
  directory: Directory,
  canPublish: PublicationAccess,
  { kind, contractJson }: Requirement
) {
  const slot = slots.find((slot) => slot.kind === kind);
  if (!slot) return;
  if (!canPublish('contract:signing-identity:read', false)) return [];
  const { field, catalog } = slot;
  const contract = JSON.parse(contractJson);
  if (contract.schemaVersion !== 1 || !contract[field]) return [];
  const valid = (row: Fields) => row.status === 'ACTIVE';
  const now = Date.now();
  const candidates: EnvironmentBindingCandidate[] = [];
  for (const row of directory[catalog]) {
    if (row[field] !== contract[field]) continue;
    const entity =
      slot.kind === 'SIGNING_ENTITY' ? row : directory.entities.find((item) => item.id === row.signingEntityId);
    if (!entity || !valid(entity)) continue;
    const revision = [entity.id, entity.versionNo];
    let label = String(entity.entityCode);
    if (slot.kind === 'SIGNING_SIGNER') {
      const profile = directory.signers.find((item) => item.id === row.signerProfileId);
      if (!profile || !valid(profile) || !effectiveGrant(row, now)) continue;
      revision.push(profile.id, profile.versionNo, row.id, row.versionNo);
      label = profile.signerCode + ' / ' + label;
    } else if (slot.kind === 'SIGNING_SEAL') {
      if (!valid(row)) continue;
      revision.push(row.id, row.versionNo);
      label = String(row.sealCode);
    }
    candidates.push({
      value: { kind: slot.kind, resourceId: String(row.id) },
      label,
      targetConfigRevision: revision.join(':')
    });
  }
  return candidates.sort((a, b) => (a.label < b.label ? -1 : a.label > b.label ? 1 : 0));
}
