package io.saasforge.contract.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record ContractInstance(
        Long id,
        Long tenantId,
        Long sourceAppId,
        String bizType,
        String bizId,
        String contractNo,
        Long templateId,
        Long templateVersionId,
        String generatedFileCode,
        String signedFileCode,
        ContractInstanceStatus status,
        String idempotencyKey,
        Long signingEntityId,
        Long signerProfileId,
        Long sealProfileId,
        Map<String, Object> variableSnapshot,
        Map<String, Object> signingEntitySnapshot,
        List<Map<String, Object>> signerSnapshot,
        Map<String, Object> signingPolicySnapshot,
        List<Map<String, Object>> signFieldSnapshot,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {

    public ContractInstance {
        id = ContractSigningDomainSupport.requirePositive(id, "id");
        tenantId = ContractSigningDomainSupport.requirePositive(tenantId, "tenantId");
        sourceAppId = ContractSigningDomainSupport.requirePositive(sourceAppId, "sourceAppId");
        bizType = ContractSigningDomainSupport.requireText(bizType, "bizType");
        bizId = ContractSigningDomainSupport.requireText(bizId, "bizId");
        contractNo = ContractSigningDomainSupport.requireText(contractNo, "contractNo");
        templateId = ContractSigningDomainSupport.requirePositive(templateId, "templateId");
        templateVersionId = ContractSigningDomainSupport.requirePositive(templateVersionId, "templateVersionId");
        generatedFileCode = ContractSigningDomainSupport.optionalText(generatedFileCode);
        signedFileCode = ContractSigningDomainSupport.optionalText(signedFileCode);
        status = Objects.requireNonNull(status, "status must not be null");
        idempotencyKey = ContractSigningDomainSupport.requireText(idempotencyKey, "idempotencyKey");
        signingEntityId = ContractSigningDomainSupport.requirePositive(signingEntityId, "signingEntityId");
        signerProfileId = ContractSigningDomainSupport.requirePositive(signerProfileId, "signerProfileId");
        if (sealProfileId != null) {
            sealProfileId = ContractSigningDomainSupport.requirePositive(sealProfileId, "sealProfileId");
        }
        variableSnapshot = ContractSigningDomainSupport.immutableSnapshot(variableSnapshot);
        signingEntitySnapshot = ContractSigningDomainSupport.immutableSnapshot(signingEntitySnapshot);
        signerSnapshot = ContractSigningDomainSupport.immutableSnapshotList(signerSnapshot);
        signingPolicySnapshot = ContractSigningDomainSupport.immutableSnapshot(signingPolicySnapshot);
        signFieldSnapshot = ContractSigningDomainSupport.immutableSnapshotList(signFieldSnapshot);
        createdAt = ContractSigningDomainSupport.requireInstant(createdAt, "createdAt");
        updatedAt = ContractSigningDomainSupport.requireInstant(updatedAt, "updatedAt");
        ContractSigningDomainSupport.requireChronology(createdAt, updatedAt);
        versionNo = ContractSigningDomainSupport.requireNonNegative(versionNo, "versionNo");
        requireFilesForStatus(status, generatedFileCode, signedFileCode);
    }

    public static ContractInstance preparing(
            Long id,
            Long tenantId,
            Long sourceAppId,
            String bizType,
            String bizId,
            String contractNo,
            Long templateId,
            Long templateVersionId,
            String idempotencyKey,
            Long signingEntityId,
            Long signerProfileId,
            Long sealProfileId,
            Map<String, Object> variableSnapshot,
            Map<String, Object> signingEntitySnapshot,
            List<Map<String, Object>> signerSnapshot,
            Map<String, Object> signingPolicySnapshot,
            List<Map<String, Object>> signFieldSnapshot,
            Instant now
    ) {
        return new ContractInstance(
                id, tenantId, sourceAppId, bizType, bizId, contractNo, templateId, templateVersionId,
                null, null, ContractInstanceStatus.PREPARING, idempotencyKey, signingEntityId, signerProfileId,
                sealProfileId, variableSnapshot, signingEntitySnapshot, signerSnapshot, signingPolicySnapshot,
                signFieldSnapshot, now, now, 0L
        );
    }

    public ContractInstance markGenerated(String fileCode, Instant generatedAt) {
        requireStatus(ContractInstanceStatus.PREPARING, "generate");
        return copy(
                ContractSigningDomainSupport.requireText(fileCode, "generatedFileCode"),
                signedFileCode,
                ContractInstanceStatus.GENERATED,
                generatedAt
        );
    }

    public ContractInstance markGenerationFailed(Instant failedAt) {
        requireStatus(ContractInstanceStatus.PREPARING, "fail generation");
        return copy(null, null, ContractInstanceStatus.FAILED, failedAt);
    }

    public ContractInstance retryGeneration(Instant retriedAt) {
        if (status != ContractInstanceStatus.FAILED) {
            throw new IllegalStateException("only failed contract generation can be retried");
        }
        return copy(null, null, ContractInstanceStatus.PREPARING, retriedAt);
    }

    public ContractInstance startSigning(Instant startedAt) {
        requireStatus(ContractInstanceStatus.GENERATED, "start signing");
        return copy(generatedFileCode, signedFileCode, ContractInstanceStatus.SIGNING, startedAt);
    }

    public ContractInstance markSigningAttemptFailed(Instant failedAt) {
        requireStatus(ContractInstanceStatus.SIGNING, "fail signing attempt");
        return copy(generatedFileCode, null, ContractInstanceStatus.GENERATED, failedAt);
    }

    public ContractInstance markSigned(String fileCode, Instant signedAt) {
        requireStatus(ContractInstanceStatus.SIGNING, "complete signing");
        return copy(
                generatedFileCode,
                ContractSigningDomainSupport.optionalText(fileCode),
                ContractInstanceStatus.SIGNED,
                signedAt
        );
    }

    public ContractInstance attachSignedFile(String fileCode, Instant archivedAt) {
        requireStatus(ContractInstanceStatus.SIGNED, "attach signed file");
        String nextSignedFileCode = ContractSigningDomainSupport.requireText(fileCode, "signedFileCode");
        if (signedFileCode != null) {
            if (signedFileCode.equals(nextSignedFileCode)) {
                return this;
            }
            throw new IllegalStateException("signed file code conflict");
        }
        return copy(generatedFileCode, nextSignedFileCode, ContractInstanceStatus.SIGNED, archivedAt);
    }

    public ContractInstance markSignRejected(Instant rejectedAt) {
        requireStatus(ContractInstanceStatus.SIGNING, "reject signing");
        return copy(generatedFileCode, null, ContractInstanceStatus.SIGN_REJECTED, rejectedAt);
    }

    public ContractInstance markSignExpired(Instant expiredAt) {
        requireStatus(ContractInstanceStatus.SIGNING, "expire signing");
        return copy(generatedFileCode, null, ContractInstanceStatus.SIGN_EXPIRED, expiredAt);
    }

    public ContractInstance cancel(Instant cancelledAt) {
        if (status != ContractInstanceStatus.GENERATED && status != ContractInstanceStatus.SIGNING) {
            throw new IllegalStateException("contract cannot be cancelled in status " + status);
        }
        return copy(generatedFileCode, null, ContractInstanceStatus.CANCELLED, cancelledAt);
    }

    @Override
    public String toString() {
        return "ContractInstance[id=" + id + ", tenantId=" + tenantId + ", sourceAppId=" + sourceAppId
                + ", bizType=" + bizType + ", bizId=" + bizId + ", contractNo=" + contractNo
                + ", templateId=" + templateId + ", templateVersionId=" + templateVersionId
                + ", status=" + status + ", snapshots=<redacted>, versionNo=" + versionNo + "]";
    }

    private ContractInstance copy(
            String nextGeneratedFileCode,
            String nextSignedFileCode,
            ContractInstanceStatus nextStatus,
            Instant transitionAt
    ) {
        Instant requiredAt = ContractSigningDomainSupport.requireTransitionTime(transitionAt, updatedAt);
        return new ContractInstance(
                id, tenantId, sourceAppId, bizType, bizId, contractNo, templateId, templateVersionId,
                nextGeneratedFileCode, nextSignedFileCode, nextStatus, idempotencyKey, signingEntityId,
                signerProfileId, sealProfileId, variableSnapshot, signingEntitySnapshot, signerSnapshot,
                signingPolicySnapshot, signFieldSnapshot, createdAt, requiredAt, versionNo + 1
        );
    }

    private void requireStatus(ContractInstanceStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException("cannot " + action + " contract in status " + status);
        }
    }

    private static void requireFilesForStatus(
            ContractInstanceStatus status,
            String generatedFileCode,
            String signedFileCode
    ) {
        if (status != ContractInstanceStatus.PREPARING
                && status != ContractInstanceStatus.FAILED
                && generatedFileCode == null) {
            throw new IllegalArgumentException("generatedFileCode is required in status " + status);
        }
    }
}
