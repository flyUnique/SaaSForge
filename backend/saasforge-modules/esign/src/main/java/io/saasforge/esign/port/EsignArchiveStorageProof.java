package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.file.port.SystemFileStorageProof;

/** A signed archive's immutable content and owning physical Job attempt. */
public record EsignArchiveStorageProof(EsignProviderExecution.JobClaim claim, Long flowId, long flowVersion,
        EsignProvider provider, String providerFlowId, String bizType, String bizId, String contentType,
        long sizeBytes, String sha256) implements SystemFileStorageProof {

    public EsignArchiveStorageProof {
        if (claim == null || claim.tenantId() == null || claim.tenantId() < 1 || claim.sourceAppId() == null
                || claim.sourceAppId() < 1 || claim.jobId() == null || claim.jobId() < 1 || claim.attempt() < 1
                || flowId == null || flowId < 1 || flowVersion < 0 || provider == null || blank(providerFlowId)
                || blank(bizType) || blank(bizId) || blank(contentType) || sizeBytes < 1
                || sha256 == null || !sha256.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("esign archive proof is invalid");
        }
    }

    public String reference() {
        return "esign-archive:" + claim.jobId() + ":" + flowId;
    }

    public String idempotencyKey() { return "esign_signed_file:" + flowId; }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
}
