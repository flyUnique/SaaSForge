package io.saasforge.contract.domain;

import java.util.Map;

public record ContractSigningSelection(
        Long signingEntityId,
        Long signerProfileId,
        Long authorizationId,
        Long sealProfileId,
        Map<String, Object> entitySnapshot,
        Map<String, Object> signerSnapshot,
        Map<String, Object> sealSnapshot
) {

    public ContractSigningSelection {
        signingEntityId = ContractSigningDomainSupport.requirePositive(signingEntityId, "signingEntityId");
        signerProfileId = ContractSigningDomainSupport.requirePositive(signerProfileId, "signerProfileId");
        authorizationId = ContractSigningDomainSupport.requirePositive(authorizationId, "authorizationId");
        if (sealProfileId != null) {
            sealProfileId = ContractSigningDomainSupport.requirePositive(sealProfileId, "sealProfileId");
        }
        entitySnapshot = ContractSigningDomainSupport.immutableSnapshot(entitySnapshot);
        signerSnapshot = ContractSigningDomainSupport.immutableSnapshot(signerSnapshot);
        sealSnapshot = ContractSigningDomainSupport.immutableSnapshot(sealSnapshot);
    }

    @Override
    public String toString() {
        return "ContractSigningSelection[signingEntityId=" + signingEntityId
                + ", signerProfileId=" + signerProfileId
                + ", authorizationId=" + authorizationId
                + ", sealProfileId=" + sealProfileId
                + ", snapshots=<redacted>]";
    }
}
