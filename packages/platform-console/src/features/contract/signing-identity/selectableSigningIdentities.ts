import type { ContractSigningIdentityCatalog } from '../../../entities/contract/types';
import { isoInstantBoundary } from '../../../shared/utils/isoInstant';

// Directory rows remain available for maintenance after a linked profile has been disabled.
export function selectableSigningIdentities(catalog: ContractSigningIdentityCatalog, at = Date.now()) {
  const entities = catalog.entities.filter((row) => row.status === 'ACTIVE');
  const signers = catalog.signers.filter((row) => row.status === 'ACTIVE');
  const entityIds = new Set(entities.map((row) => row.id));
  const signerIds = new Set(signers.map((row) => row.id));
  return {
    entities,
    signers,
    authorizations: catalog.authorizations.filter((row) =>
      row.authorizationStatus === 'ACTIVE' && entityIds.has(row.signingEntityId) && signerIds.has(row.signerProfileId)
      && (!row.effectiveFrom || isoInstantBoundary(row.effectiveFrom) <= at)
      && (!row.effectiveTo || at < isoInstantBoundary(row.effectiveTo))
    ),
    seals: catalog.seals.filter((row) => row.status === 'ACTIVE' && entityIds.has(row.signingEntityId))
  };
}
