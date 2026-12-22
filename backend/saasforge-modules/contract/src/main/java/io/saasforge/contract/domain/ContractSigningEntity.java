package io.saasforge.contract.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ContractSigningEntity(
        Long id,
        Long appId,
        String entityCode,
        String entityName,
        String registrationNo,
        String jurisdiction,
        String registeredAddress,
        ContractSigningIdentityStatus status,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {

    public ContractSigningEntity {
        id = ContractSigningDomainSupport.requirePositive(id, "id");
        appId = ContractSigningDomainSupport.requirePositive(appId, "appId");
        entityCode = ContractSigningDomainSupport.normalizeCode(entityCode, "entityCode");
        entityName = ContractSigningDomainSupport.requireText(entityName, "entityName");
        registrationNo = ContractSigningDomainSupport.optionalText(registrationNo);
        jurisdiction = ContractSigningDomainSupport.optionalText(jurisdiction);
        registeredAddress = ContractSigningDomainSupport.optionalText(registeredAddress);
        status = Objects.requireNonNull(status, "status must not be null");
        createdAt = ContractSigningDomainSupport.requireInstant(createdAt, "createdAt");
        updatedAt = ContractSigningDomainSupport.requireInstant(updatedAt, "updatedAt");
        ContractSigningDomainSupport.requireChronology(createdAt, updatedAt);
        versionNo = ContractSigningDomainSupport.requireNonNegative(versionNo, "versionNo");
    }

    public static ContractSigningEntity create(
            Long id,
            Long appId,
            String entityCode,
            String entityName,
            String registrationNo,
            String jurisdiction,
            String registeredAddress,
            Instant now
    ) {
        return new ContractSigningEntity(
                id,
                appId,
                entityCode,
                entityName,
                registrationNo,
                jurisdiction,
                registeredAddress,
                ContractSigningIdentityStatus.ACTIVE,
                now,
                now,
                0
        );
    }

    public ContractSigningEntity disable(Instant disabledAt) {
        if (status == ContractSigningIdentityStatus.DISABLED) {
            throw new IllegalStateException("signing entity is already disabled");
        }
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(disabledAt, updatedAt);
        return new ContractSigningEntity(
                id,
                appId,
                entityCode,
                entityName,
                registrationNo,
                jurisdiction,
                registeredAddress,
                ContractSigningIdentityStatus.DISABLED,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    public ContractSigningEntity updateDetails(
            String newEntityCode,
            String newEntityName,
            String newRegistrationNo,
            String newJurisdiction,
            String newRegisteredAddress,
            Instant changedAt
    ) {
        if (status == ContractSigningIdentityStatus.DISABLED) {
            throw new IllegalStateException("disabled signing entity cannot be updated");
        }
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return new ContractSigningEntity(
                id,
                appId,
                newEntityCode,
                newEntityName,
                newRegistrationNo,
                newJurisdiction,
                newRegisteredAddress,
                status,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("signingEntityId", id);
        values.put("entityCode", entityCode);
        values.put("entityName", entityName);
        values.put("registrationNo", registrationNo);
        values.put("jurisdiction", jurisdiction);
        values.put("registeredAddress", registeredAddress);
        return ContractSigningDomainSupport.immutableSnapshot(values);
    }

    @Override
    public String toString() {
        return "ContractSigningEntity[id=" + id
                + ", appId=" + appId
                + ", entityCode=" + entityCode
                + ", entityName=" + entityName
                + ", registrationNo=<redacted>"
                + ", jurisdiction=" + jurisdiction
                + ", registeredAddress=<redacted>"
                + ", status=" + status
                + ", versionNo=" + versionNo + "]";
    }
}
