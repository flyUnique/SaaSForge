package io.saasforge.contract.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ContractSealProfile(
        Long id,
        Long appId,
        Long signingEntityId,
        String sealCode,
        String sealName,
        String purpose,
        ContractSigningIdentityStatus status,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {

    public ContractSealProfile {
        id = ContractSigningDomainSupport.requirePositive(id, "id");
        appId = ContractSigningDomainSupport.requirePositive(appId, "appId");
        signingEntityId = ContractSigningDomainSupport.requirePositive(signingEntityId, "signingEntityId");
        sealCode = ContractSigningDomainSupport.normalizeCode(sealCode, "sealCode");
        sealName = ContractSigningDomainSupport.requireText(sealName, "sealName");
        purpose = ContractSigningDomainSupport.requireText(purpose, "purpose");
        status = Objects.requireNonNull(status, "status must not be null");
        createdAt = ContractSigningDomainSupport.requireInstant(createdAt, "createdAt");
        updatedAt = ContractSigningDomainSupport.requireInstant(updatedAt, "updatedAt");
        ContractSigningDomainSupport.requireChronology(createdAt, updatedAt);
        versionNo = ContractSigningDomainSupport.requireNonNegative(versionNo, "versionNo");
    }

    public static ContractSealProfile create(
            Long id,
            Long appId,
            Long signingEntityId,
            String sealCode,
            String sealName,
            String purpose,
            Instant now
    ) {
        return new ContractSealProfile(
                id,
                appId,
                signingEntityId,
                sealCode,
                sealName,
                purpose,
                ContractSigningIdentityStatus.ACTIVE,
                now,
                now,
                0
        );
    }

    public ContractSealProfile disable(Instant disabledAt) {
        if (status == ContractSigningIdentityStatus.DISABLED) {
            throw new IllegalStateException("seal profile is already disabled");
        }
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(disabledAt, updatedAt);
        return new ContractSealProfile(
                id,
                appId,
                signingEntityId,
                sealCode,
                sealName,
                purpose,
                ContractSigningIdentityStatus.DISABLED,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    public ContractSealProfile updateDetails(
            String newSealCode,
            String newSealName,
            String newPurpose,
            Instant changedAt
    ) {
        if (status == ContractSigningIdentityStatus.DISABLED) {
            throw new IllegalStateException("disabled seal profile cannot be updated");
        }
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return new ContractSealProfile(
                id,
                appId,
                signingEntityId,
                newSealCode,
                newSealName,
                newPurpose,
                status,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("sealProfileId", id);
        values.put("signingEntityId", signingEntityId);
        values.put("sealCode", sealCode);
        values.put("sealName", sealName);
        values.put("purpose", purpose);
        return ContractSigningDomainSupport.immutableSnapshot(values);
    }

    @Override
    public String toString() {
        return "ContractSealProfile[id=" + id
                + ", appId=" + appId
                + ", signingEntityId=" + signingEntityId
                + ", sealCode=" + sealCode
                + ", sealName=" + sealName
                + ", purpose=" + purpose
                + ", status=" + status
                + ", versionNo=" + versionNo + "]";
    }
}
