package io.saasforge.contract.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ContractSigningAuthorization(
        Long id,
        Long appId,
        Long signingEntityId,
        Long signerProfileId,
        ContractSigningCapacity capacity,
        ContractSigningAuthorizationStatus authorizationStatus,
        Instant effectiveFrom,
        Instant effectiveTo,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {

    public ContractSigningAuthorization {
        id = ContractSigningDomainSupport.requirePositive(id, "id");
        appId = ContractSigningDomainSupport.requirePositive(appId, "appId");
        signingEntityId = ContractSigningDomainSupport.requirePositive(signingEntityId, "signingEntityId");
        signerProfileId = ContractSigningDomainSupport.requirePositive(signerProfileId, "signerProfileId");
        capacity = Objects.requireNonNull(capacity, "capacity must not be null");
        authorizationStatus = Objects.requireNonNull(
                authorizationStatus,
                "authorizationStatus must not be null"
        );
        if (effectiveFrom != null && effectiveTo != null && !effectiveTo.isAfter(effectiveFrom)) {
            throw new IllegalArgumentException("effectiveTo must be after effectiveFrom");
        }
        createdAt = ContractSigningDomainSupport.requireInstant(createdAt, "createdAt");
        updatedAt = ContractSigningDomainSupport.requireInstant(updatedAt, "updatedAt");
        ContractSigningDomainSupport.requireChronology(createdAt, updatedAt);
        versionNo = ContractSigningDomainSupport.requireNonNegative(versionNo, "versionNo");
    }

    public static ContractSigningAuthorization create(
            Long id,
            Long appId,
            Long signingEntityId,
            Long signerProfileId,
            ContractSigningCapacity capacity,
            Instant effectiveFrom,
            Instant effectiveTo,
            Instant now
    ) {
        return new ContractSigningAuthorization(
                id,
                appId,
                signingEntityId,
                signerProfileId,
                capacity,
                ContractSigningAuthorizationStatus.ACTIVE,
                effectiveFrom,
                effectiveTo,
                now,
                now,
                0
        );
    }

    public boolean isEffective(Instant at) {
        Instant requiredAt = ContractSigningDomainSupport.requireInstant(at, "at");
        return authorizationStatus == ContractSigningAuthorizationStatus.ACTIVE
                && (effectiveFrom == null || !requiredAt.isBefore(effectiveFrom))
                && (effectiveTo == null || requiredAt.isBefore(effectiveTo));
    }

    public ContractSigningAuthorization disable(Instant disabledAt) {
        if (authorizationStatus == ContractSigningAuthorizationStatus.DISABLED) {
            throw new IllegalStateException("signing authorization is already disabled");
        }
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(disabledAt, updatedAt);
        return new ContractSigningAuthorization(
                id,
                appId,
                signingEntityId,
                signerProfileId,
                capacity,
                ContractSigningAuthorizationStatus.DISABLED,
                effectiveFrom,
                effectiveTo,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    public ContractSigningAuthorization updateDetails(
            ContractSigningCapacity newCapacity,
            Instant newEffectiveFrom,
            Instant newEffectiveTo,
            Instant changedAt
    ) {
        if (authorizationStatus == ContractSigningAuthorizationStatus.DISABLED) {
            throw new IllegalStateException("disabled signing authorization cannot be updated");
        }
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return new ContractSigningAuthorization(
                id,
                appId,
                signingEntityId,
                signerProfileId,
                newCapacity,
                authorizationStatus,
                newEffectiveFrom,
                newEffectiveTo,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("signingAuthorizationId", id);
        values.put("signingEntityId", signingEntityId);
        values.put("signerProfileId", signerProfileId);
        values.put("capacity", capacity.name());
        values.put("effectiveFrom", effectiveFrom);
        values.put("effectiveTo", effectiveTo);
        return ContractSigningDomainSupport.immutableSnapshot(values);
    }
}
