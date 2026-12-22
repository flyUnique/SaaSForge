package io.saasforge.fileparsing.core.stage;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.file.port.SystemFileStorageProof;

import java.time.Instant;
import java.util.Objects;

/** The actual remote dispatch attempt and the one committed receipt it may prepare for invocation. */
public record FileParseRemoteDispatchStorageProof(Attempt attempt, String fileCode, String artifactRole, String outputSlot)
        implements SystemFileStorageProof {

    public FileParseRemoteDispatchStorageProof {
        Objects.requireNonNull(attempt);
        requireText(fileCode);
        requireText(artifactRole);
        if (outputSlot != null) requireText(outputSlot);
    }

    public record Attempt(Long tenantId, Long sourceAppId, Long jobId, int attemptNo, Instant startedAt,
                          Long parentJobId, Long requestId, Long receiptId, long receiptVersion) {
        public Attempt {
            requireId(tenantId);
            requireId(sourceAppId);
            requireId(jobId);
            requireId(parentJobId);
            requireId(requestId);
            requireId(receiptId);
            Objects.requireNonNull(startedAt);
            if (jobId.equals(parentJobId) || attemptNo < 1 || receiptVersion < 0) {
                throw new IllegalArgumentException("Invalid remote FileParse attempt");
            }
        }

        public static Attempt capture(AsyncJob job, Long parentJobId, Long requestId, Long receiptId, long receiptVersion) {
            if (job == null || job.status() != AsyncJobStatus.RUNNING || job.startedAt() == null) return null;
            return new Attempt(job.tenantId(), job.sourceAppId(), job.jobId(), job.attempts(), job.startedAt(),
                    parentJobId, requestId, receiptId, receiptVersion);
        }

        public String reference() {
            return "file-parse-remote-dispatch:" + jobId + ":attempt:" + attemptNo + ":receipt:" + receiptId;
        }
    }

    private static void requireId(Long value) {
        if (value == null || value < 1) throw new IllegalArgumentException("Positive FileParse identity required");
    }

    private static void requireText(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Exact FileParse artifact required");
    }
}
