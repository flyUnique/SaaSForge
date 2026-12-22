package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.file.port.SystemFileStorageProof;

/** Exact document and business binding resolved by the File adapter for one prepare attempt. */
public record EsignPrepareStorageProof(FlowSource source, Long fileId, Long bindingId, String role,
        long sizeBytes, String sha256) implements SystemFileStorageProof {

    public EsignPrepareStorageProof {
        if (source == null || !positive(fileId) || !positive(bindingId) || blank(role) || sizeBytes < 1
                || sha256 != null && !sha256.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("esign prepare file proof is invalid");
        }
    }

    public String reference() {
        return "esign-prepare:" + source.claim().jobId() + ":" + source.claim().attempt() + ":" + source.flowId();
    }

    public record FlowSource(EsignProviderExecution.JobClaim claim, Long flowId, long flowVersion,
            EsignProvider provider, String fileCode, String bizType, String bizId) {
        public FlowSource {
            if (claim == null || !positive(claim.tenantId()) || !positive(claim.sourceAppId()) || !positive(claim.jobId())
                    || claim.attempt() < 1 || !positive(flowId) || flowVersion < 0 || provider == null
                    || blank(fileCode) || blank(bizType) || blank(bizId)) {
                throw new IllegalArgumentException("esign prepare source is invalid");
            }
        }
    }

    private static boolean positive(Long value) { return value != null && value > 0; }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
}
