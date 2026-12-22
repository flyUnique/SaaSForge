package io.saasforge.contract.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ContractSignerProfile(
        Long id,
        Long appId,
        String signerCode,
        String signerName,
        String mobile,
        String email,
        ContractSigningIdentityStatus status,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {

    public ContractSignerProfile {
        id = ContractSigningDomainSupport.requirePositive(id, "id");
        appId = ContractSigningDomainSupport.requirePositive(appId, "appId");
        signerCode = ContractSigningDomainSupport.normalizeCode(signerCode, "signerCode");
        signerName = ContractSigningDomainSupport.requireText(signerName, "signerName");
        mobile = ContractSigningDomainSupport.optionalText(mobile);
        email = ContractSigningDomainSupport.optionalText(email);
        status = Objects.requireNonNull(status, "status must not be null");
        createdAt = ContractSigningDomainSupport.requireInstant(createdAt, "createdAt");
        updatedAt = ContractSigningDomainSupport.requireInstant(updatedAt, "updatedAt");
        ContractSigningDomainSupport.requireChronology(createdAt, updatedAt);
        versionNo = ContractSigningDomainSupport.requireNonNegative(versionNo, "versionNo");
    }

    public static ContractSignerProfile create(
            Long id,
            Long appId,
            String signerCode,
            String signerName,
            String mobile,
            String email,
            Instant now
    ) {
        return new ContractSignerProfile(
                id,
                appId,
                signerCode,
                signerName,
                mobile,
                email,
                ContractSigningIdentityStatus.ACTIVE,
                now,
                now,
                0
        );
    }

    public ContractSignerProfile disable(Instant disabledAt) {
        if (status == ContractSigningIdentityStatus.DISABLED) {
            throw new IllegalStateException("signer profile is already disabled");
        }
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(disabledAt, updatedAt);
        return new ContractSignerProfile(
                id,
                appId,
                signerCode,
                signerName,
                mobile,
                email,
                ContractSigningIdentityStatus.DISABLED,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    public ContractSignerProfile updateDetails(
            String newSignerCode,
            String newSignerName,
            String newMobile,
            String newEmail,
            Instant changedAt
    ) {
        if (status == ContractSigningIdentityStatus.DISABLED) {
            throw new IllegalStateException("disabled signer profile cannot be updated");
        }
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return new ContractSignerProfile(
                id,
                appId,
                newSignerCode,
                newSignerName,
                newMobile,
                newEmail,
                status,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("signerProfileId", id);
        values.put("signerCode", signerCode);
        values.put("signerName", signerName);
        values.put("mobile", mobile);
        values.put("email", email);
        return ContractSigningDomainSupport.immutableSnapshot(values);
    }

    @Override
    public String toString() {
        return "ContractSignerProfile[id=" + id
                + ", appId=" + appId
                + ", signerCode=" + signerCode
                + ", signerName=" + signerName
                + ", mobile=<redacted>"
                + ", email=<redacted>"
                + ", status=" + status
                + ", versionNo=" + versionNo + "]";
    }
}
