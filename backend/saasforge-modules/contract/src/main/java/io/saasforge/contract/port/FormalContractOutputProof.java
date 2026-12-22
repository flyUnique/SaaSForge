package io.saasforge.contract.port;

import io.saasforge.file.port.SystemFileStorageProof;

import java.util.Objects;

/** The PDF produced for the original accepted Contract generation and its current running attempt. */
public record FormalContractOutputProof(Generation generation, long sizeBytes, String checksumSha256)
        implements SystemFileStorageProof {

    public static final String KEY_PREFIX = "contract-generated-pdf:";

    public FormalContractOutputProof {
        Objects.requireNonNull(generation);
        if (sizeBytes < 1 || checksumSha256 == null || !checksumSha256.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid Contract generation output");
        }
    }

    public String auditReference() {
        var attempt = generation.owner().attempt();
        return "contract-generate-output:" + attempt.jobId() + ":" + attempt.number();
    }

    /** Identifies the accepted generation for local recovery before any new output is produced. */
    public record Generation(FormalContractSourceProof.Owner owner, Long documentTemplateId,
            Long documentRevisionId, Long documentMappingId) implements SystemFileStorageProof {

        public Generation {
            Objects.requireNonNull(owner);
            Objects.requireNonNull(documentTemplateId);
            Objects.requireNonNull(documentRevisionId);
            Objects.requireNonNull(documentMappingId);
        }

        public String idempotencyKey() {
            return KEY_PREFIX + owner.instanceId();
        }

        public String executionReference() {
            return "async_job:" + owner.attempt().jobId();
        }
    }
}
