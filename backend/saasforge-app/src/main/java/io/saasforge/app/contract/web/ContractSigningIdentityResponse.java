package io.saasforge.app.contract.web;

import io.saasforge.contract.application.ContractSigningIdentityCatalog;
import io.saasforge.contract.application.ContractSigningIdentityCatalog.SealProfileSummary;
import io.saasforge.contract.application.ContractSigningIdentityCatalog.SignerProfileSummary;
import io.saasforge.contract.application.ContractSigningIdentityCatalog.SigningAuthorizationSummary;
import io.saasforge.contract.application.ContractSigningIdentityCatalog.SigningEntitySummary;
import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSigningAuthorization;
import io.saasforge.contract.domain.ContractSigningEntity;

import java.util.List;

public record ContractSigningIdentityResponse(
        List<SigningEntitySummary> entities,
        List<SignerProfileSummary> signers,
        List<SigningAuthorizationSummary> authorizations,
        List<SealProfileSummary> seals
) {

    public ContractSigningIdentityResponse {
        entities = List.copyOf(entities);
        signers = List.copyOf(signers);
        authorizations = List.copyOf(authorizations);
        seals = List.copyOf(seals);
    }

    static ContractSigningIdentityResponse from(ContractSigningIdentityCatalog catalog) {
        return new ContractSigningIdentityResponse(
                catalog.entities(), catalog.signers(), catalog.authorizations(), catalog.seals()
        );
    }

    static SigningEntitySummary from(ContractSigningEntity entity) {
        return ContractSigningIdentityCatalog.from(List.of(entity), List.of(), List.of(), List.of())
                .entities().getFirst();
    }

    static SignerProfileSummary from(ContractSignerProfile signer) {
        return ContractSigningIdentityCatalog.from(List.of(), List.of(signer), List.of(), List.of())
                .signers().getFirst();
    }

    static SigningAuthorizationSummary from(ContractSigningAuthorization authorization) {
        return ContractSigningIdentityCatalog.from(List.of(), List.of(), List.of(authorization), List.of())
                .authorizations().getFirst();
    }

    static SealProfileSummary from(ContractSealProfile seal) {
        return ContractSigningIdentityCatalog.from(List.of(), List.of(), List.of(), List.of(seal))
                .seals().getFirst();
    }
}
