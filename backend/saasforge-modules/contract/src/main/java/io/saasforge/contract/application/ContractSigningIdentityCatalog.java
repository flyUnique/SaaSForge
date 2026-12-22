package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSigningAuthorization;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.contract.domain.ContractSigningEntity;

import java.time.Instant;
import java.util.List;

public record ContractSigningIdentityCatalog(
        List<SigningEntitySummary> entities,
        List<SignerProfileSummary> signers,
        List<SigningAuthorizationSummary> authorizations,
        List<SealProfileSummary> seals
) {
    public ContractSigningIdentityCatalog {
        entities = List.copyOf(entities);
        signers = List.copyOf(signers);
        authorizations = List.copyOf(authorizations);
        seals = List.copyOf(seals);
    }

    public static ContractSigningIdentityCatalog from(
            List<ContractSigningEntity> entities,
            List<ContractSignerProfile> signers,
            List<ContractSigningAuthorization> authorizations,
            List<ContractSealProfile> seals
    ) {
        return new ContractSigningIdentityCatalog(
                entities.stream().map(SigningEntitySummary::from).toList(),
                signers.stream().map(SignerProfileSummary::from).toList(),
                authorizations.stream().map(SigningAuthorizationSummary::from).toList(),
                seals.stream().map(SealProfileSummary::from).toList()
        );
    }

    public record SigningEntitySummary(
            Long id,
            String entityCode,
            String entityName,
            String registrationNoMasked,
            String jurisdiction,
            String registeredAddressMasked,
            String status,
            long versionNo
    ) {
        private static SigningEntitySummary from(ContractSigningEntity entity) {
            return new SigningEntitySummary(
                    entity.id(),
                    entity.entityCode(),
                    entity.entityName(),
                    maskSecret(entity.registrationNo()),
                    entity.jurisdiction(),
                    maskSecret(entity.registeredAddress()),
                    entity.status().name(),
                    entity.versionNo()
            );
        }
    }

    public record SignerProfileSummary(
            Long id,
            String signerCode,
            String signerName,
            String mobileMasked,
            String emailMasked,
            String status,
            long versionNo
    ) {
        private static SignerProfileSummary from(ContractSignerProfile signer) {
            return new SignerProfileSummary(
                    signer.id(),
                    signer.signerCode(),
                    signer.signerName(),
                    maskMobile(signer.mobile()),
                    maskEmail(signer.email()),
                    signer.status().name(),
                    signer.versionNo()
            );
        }
    }

    public record SigningAuthorizationSummary(
            Long id,
            Long signingEntityId,
            Long signerProfileId,
            ContractSigningCapacity capacity,
            String authorizationStatus,
            Instant effectiveFrom,
            Instant effectiveTo,
            long versionNo
    ) {
        private static SigningAuthorizationSummary from(ContractSigningAuthorization authorization) {
            return new SigningAuthorizationSummary(
                    authorization.id(),
                    authorization.signingEntityId(),
                    authorization.signerProfileId(),
                    authorization.capacity(),
                    authorization.authorizationStatus().name(),
                    authorization.effectiveFrom(),
                    authorization.effectiveTo(),
                    authorization.versionNo()
            );
        }
    }

    public record SealProfileSummary(
            Long id,
            Long signingEntityId,
            String sealCode,
            String sealName,
            String purpose,
            String status,
            long versionNo
    ) {
        private static SealProfileSummary from(ContractSealProfile seal) {
            return new SealProfileSummary(
                    seal.id(),
                    seal.signingEntityId(),
                    seal.sealCode(),
                    seal.sealName(),
                    seal.purpose(),
                    seal.status().name(),
                    seal.versionNo()
            );
        }
    }

    private static String maskMobile(String value) {
        if (value == null) {
            return null;
        }
        if (value.length() <= 7) {
            return maskSecret(value);
        }
        return value.substring(0, 3) + "****" + value.substring(value.length() - 4);
    }

    private static String maskEmail(String value) {
        if (value == null) {
            return null;
        }
        int separator = value.indexOf('@');
        if (separator <= 0) {
            return maskSecret(value);
        }
        return value.charAt(0) + "***" + value.substring(separator);
    }

    private static String maskSecret(String value) {
        if (value == null) {
            return null;
        }
        if (value.length() <= 2) {
            return "***";
        }
        return value.charAt(0) + "***" + value.charAt(value.length() - 1);
    }
}
