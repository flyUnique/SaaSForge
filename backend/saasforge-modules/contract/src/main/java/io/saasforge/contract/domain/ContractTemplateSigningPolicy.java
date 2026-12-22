package io.saasforge.contract.domain;

import io.saasforge.esign.domain.EsignSignMode;

import java.time.Instant;
import java.util.Objects;

public record ContractTemplateSigningPolicy(
        Long id,
        Long appId,
        Long templateVersionId,
        EsignSignMode signMode,
        int signDeadlineDays,
        boolean allowRuntimeSelection,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    public ContractTemplateSigningPolicy {
        id = ContractSigningDomainSupport.requirePositive(id, "id");
        appId = ContractSigningDomainSupport.requirePositive(appId, "appId");
        templateVersionId = ContractSigningDomainSupport.requirePositive(templateVersionId, "templateVersionId");
        signMode = Objects.requireNonNull(signMode, "signMode must not be null");
        if (signDeadlineDays <= 0) {
            throw new IllegalArgumentException("signDeadlineDays must be positive");
        }
        createdAt = ContractSigningDomainSupport.requireInstant(createdAt, "createdAt");
        updatedAt = ContractSigningDomainSupport.requireInstant(updatedAt, "updatedAt");
        ContractSigningDomainSupport.requireChronology(createdAt, updatedAt);
        versionNo = ContractSigningDomainSupport.requireNonNegative(versionNo, "versionNo");
    }
}
