package io.saasforge.fileparsing.core.stage;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Captures the running pipeline attempt and request generation at the File handoff. */
public record FileParseStorageProof(
        Long tenantId, Long sourceAppId, Long requestId, long requestGeneration,
        Long jobId, int attempt, Instant startedAt, PreparedStage stage, PreparedUnit unit
) {

    public FileParseStorageProof(Long tenantId, Long sourceAppId, Long requestId, long requestGeneration,
            Long jobId, int attempt, Instant startedAt, PreparedStage stage) {
        this(tenantId, sourceAppId, requestId, requestGeneration, jobId, attempt, startedAt, stage, null);
    }

    public FileParseStorageProof {
        requireId(tenantId);
        requireId(sourceAppId);
        requireId(requestId);
        requireId(jobId);
        Objects.requireNonNull(startedAt);
        if (unit != null && stage == null) throw new IllegalArgumentException("A unit requires a prepared stage");
        if (requestGeneration < 0 || attempt < 1) throw new IllegalArgumentException("Invalid file parse execution generation");
    }

    public record PreparedStage(Long receiptId, long versionNo) {
        public PreparedStage {
            requireId(receiptId);
            if (versionNo < 0) throw new IllegalArgumentException("Invalid file parse receipt version");
        }
    }

    public record PreparedUnit(Long unitId, int attempt, Instant leaseUntil, PreparedUnit parent) {
        public PreparedUnit {
            requireId(unitId);
            Objects.requireNonNull(leaseUntil);
            if (attempt < 1 || parent != null && parent.parent() != null)
                throw new IllegalArgumentException("Invalid file parse unit execution identity");
        }
    }

    public FileParseStorageProof forClaimedUnit(FileParseUnitSnapshot lease) {
        if (stage == null || lease.plan().usesFlowHost() || lease.state() != FileParseUnitSnapshot.State.RUNNING
                || lease.generation() != requestGeneration || !new FileParseExecutionScope(tenantId, sourceAppId, requestId).equals(lease.scope())
                || (unit == null ? lease.parentAttempt() != null : !Objects.equals(unit.attempt(), lease.parentAttempt()))) return null;
        return new FileParseStorageProof(tenantId, sourceAppId, requestId, requestGeneration, jobId, attempt, startedAt,
                stage, new PreparedUnit(lease.unitId(), lease.attempt(), lease.leaseUntil(), unit));
    }

    public static final String PROFILE_EVIDENCE_KIND = "OCR_EXECUTION_PROFILE";
    public static final String PROFILE_EVIDENCE_PREFIX = "file-parse-ocr-profile:";
    public static final String PROFILE_READ_PURPOSE = "file-parse-ocr-profile";

    public enum Access { INITIAL_INPUT, VALIDATE_INPUT, MANAGED_FUNCTION_INPUT, OCR_PAGE, OCR_RAW_REUSE, OCR_PROFILE_REUSE }

    public enum OcrArtifact {
        RAW(FileParseArtifactRole.OCR_RAW, "file-parse-ocr-output", Integer.MAX_VALUE),
        PROFILE(FileParseArtifactRole.EVIDENCE, "file-parse-ocr-profile-output", 65_536),
        EXTRACTED(FileParseArtifactRole.EXTRACTED_JSON, "file-parse-ocr-extracted-output", 1_048_576),
        DIAGNOSTICS(FileParseArtifactRole.EVIDENCE, "file-parse-ocr-diagnostics-output", 1_048_576);

        private final FileParseArtifactRole role;
        private final String purpose;
        private final int maximumBytes;

        OcrArtifact(FileParseArtifactRole role, String purpose, int maximumBytes) {
            this.role = role;
            this.purpose = purpose;
            this.maximumBytes = maximumBytes;
        }

        public FileParseArtifactRole role() { return role; }
        public String purpose() { return purpose; }

        public boolean protectsKey(String key) {
            if (key == null) return false;
            return switch (this) {
                case RAW -> key.startsWith("file-parse-ocr:") || key.startsWith("file-parse-ocr-region:");
                case PROFILE -> key.startsWith(PROFILE_EVIDENCE_PREFIX);
                case EXTRACTED, DIAGNOSTICS -> key.startsWith("file-parse-ocr:");
            };
        }
    }

    public sealed interface OwnedOutput extends SystemFileStorageProof
            permits OcrOutput, FileParsePreprocessStorageProof.Output, FormalFileParseAiOutput {
        FileParseStorageProof execution();
        FileParseArtifactRole role();
        String purpose();
        String idempotencyKey();
        long sizeBytes();
    }

    public record OcrOutput(FileParseStorageProof execution, OcrArtifact artifact, List<Long> sourceArtifactIds,
                            String idempotencyKey, long sizeBytes, String checksumSha256) implements OwnedOutput {
        public OcrOutput(FileParseStorageProof execution, Long sourceArtifactId, String idempotencyKey,
                long sizeBytes, String checksumSha256) {
            this(execution, OcrArtifact.RAW, List.of(sourceArtifactId), idempotencyKey, sizeBytes, checksumSha256);
        }

        public OcrOutput {
            Objects.requireNonNull(execution);
            Objects.requireNonNull(artifact);
            sourceArtifactIds = List.copyOf(sourceArtifactIds);
            int count = sourceArtifactIds.size();
            boolean validSources = switch (artifact) {
                case RAW, PROFILE -> count == 1;
                case DIAGNOSTICS -> count == 2;
                case EXTRACTED -> count > 0 && count <= 1024;
            };
            if (execution.stage() == null || !validSources || !artifact.protectsKey(idempotencyKey) || sizeBytes <= 0
                    || sizeBytes > artifact.maximumBytes || checksumSha256 == null || !checksumSha256.matches("[a-f0-9]{64}"))
                throw new IllegalArgumentException("Exact OCR evidence output is required");
            sourceArtifactIds.forEach(FileParseStorageProof::requireId);
            if (sourceArtifactIds.stream().distinct().count() != count)
                throw new IllegalArgumentException("Distinct OCR source artifacts are required");
        }

        public static boolean protects(String role, String key) {
            for (var kind : OcrArtifact.values()) {
                if (kind.role().name().equals(role) && kind.protectsKey(key)) return true;
            }
            return false;
        }

        @Override public FileParseArtifactRole role() { return artifact.role(); }

        @Override public String purpose() { return artifact.purpose(); }

        public String storageReference() {
            return "file-parse-request:" + execution.requestId();
        }
    }

    public OcrOutput ocrOutput(Long sourceArtifactId, String key, byte[] bytes) {
        return ocrOutput(OcrArtifact.RAW, List.of(sourceArtifactId), key, bytes);
    }

    public OcrOutput ocrOutput(OcrArtifact artifact, List<Long> sources, String key, byte[] bytes) {
        return new OcrOutput(this, artifact, sources, key, bytes.length,
                io.saasforge.common.crypto.Sha256Digests.bytes(bytes));
    }

    /** Exact File action and artifact selected by the owning adapter. */
    public record Use(FileParseStorageProof execution, String fileCode, String artifactRole, Access access, Long artifactId)
            implements SystemFileStorageProof {
        public Use(FileParseStorageProof execution, String fileCode, String artifactRole, Access access) {
            this(execution, fileCode, artifactRole, access, null);
        }

        public Use {
            Objects.requireNonNull(execution);
            if (fileCode == null || fileCode.isBlank() || artifactRole == null || artifactRole.isBlank())
                throw new IllegalArgumentException("Exact file parse artifact is required");
            Objects.requireNonNull(access);
            if (access == Access.OCR_PROFILE_REUSE) requireId(artifactId);
            else if (execution.unit() != null && (access == Access.OCR_PAGE || access == Access.OCR_RAW_REUSE)) requireId(artifactId);
            else if (artifactId != null) throw new IllegalArgumentException("Unexpected OCR artifact identity");
        }
    }

    public static FileParseStorageProof capture(AsyncJob job, FileParseRequest request, PreparedStage stage) {
        if (job.status() != AsyncJobStatus.RUNNING || job.startedAt() == null) return null;
        return new FileParseStorageProof(job.tenantId(), job.sourceAppId(), request.requestId(), request.versionNo(),
                job.jobId(), job.attempts(), job.startedAt(), stage);
    }

    public String reference() {
        return "file-parse-job:" + jobId + ":attempt:" + attempt + (stage == null ? "" : ":receipt:" + stage.receiptId());
    }

    private static void requireId(Long id) {
        if (id == null || id < 1) throw new IllegalArgumentException("Positive file parse execution identity is required");
    }
}
