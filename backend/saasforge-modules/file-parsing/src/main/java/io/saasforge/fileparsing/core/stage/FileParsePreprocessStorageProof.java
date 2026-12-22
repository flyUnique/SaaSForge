package io.saasforge.fileparsing.core.stage;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.util.Objects;

/** Exact File handoffs for the synchronous, formal PREPROCESS stage. */
public final class FileParsePreprocessStorageProof {
    public static final String INSPECT = "file-parse-preprocess-v2";
    public static final String VERIFY = "PREPROCESS_VERIFY";
    public static final String WRITE = "file-parse-preprocess-output";
    private static final String KEY_PREFIX = "file-parse-preprocess/";

    private FileParsePreprocessStorageProof() { }

    public record Lease(Long unitId, String unitCode, String planDigest, int attempt, String tokenDigest) {
        public Lease {
            if (unitId == null || unitId < 1 || attempt < 1 || tokenDigest == null || !tokenDigest.matches("[a-f0-9]{64}")
                    || unitCode == null || unitCode.isBlank() || planDigest == null || !planDigest.matches("[a-f0-9]{64}"))
                throw new IllegalArgumentException("Exact preprocessing unit lease required");
        }

        public static Lease of(FileParsePreprocessUnit unit) {
            if (unit.state() != FileParsePreprocessUnit.State.RUNNING)
                throw new IllegalArgumentException("Running preprocessing unit required");
            return new Lease(unit.id(), unit.plan().unitCode(), unit.plan().digest(), unit.attempt(), Sha256Digests.framed(Objects.requireNonNull(unit.leaseToken())));
        }
    }

    public sealed interface Read extends SystemFileStorageProof permits Source, Stored {
        FileParseStorageProof execution();
    }

    public record Source(FileParseStorageProof execution, Long artifactId, Lease lease) implements Read {
        public Source {
            requireStage(execution);
            if (artifactId == null || artifactId < 1) throw new IllegalArgumentException("Exact preprocessing source required");
        }
    }

    /** Verifies bytes before workspace publication, against the original adopted File write. */
    public record Stored(Output output, String fileCode) implements Read {
        public Stored {
            Objects.requireNonNull(output);
            if (fileCode == null || fileCode.isBlank()) throw new IllegalArgumentException("Exact preprocessing output required");
        }

        @Override public FileParseStorageProof execution() { return output.execution(); }
    }

    public record Output(FileParseStorageProof execution, Lease lease, FileParseArtifactRole role, String contentType,
                         long sizeBytes, String checksumSha256) implements FileParseStorageProof.OwnedOutput {
        public Output {
            requireStage(execution);
            Objects.requireNonNull(lease);
            if (!outputRole(role) || contentType == null || contentType.isBlank() || sizeBytes < 1
                    || sizeBytes > 64L * 1024 * 1024 || checksumSha256 == null || !checksumSha256.matches("[a-f0-9]{64}"))
                throw new IllegalArgumentException("Exact preprocessing output required");
        }

        @Override public String idempotencyKey() {
            return key(execution.requestId(), lease.unitId(), lease.planDigest());
        }

        @Override public String purpose() { return WRITE; }
    }

    public static boolean outputRole(FileParseArtifactRole role) {
        return role == FileParseArtifactRole.PREPROCESS_PAGE || role == FileParseArtifactRole.NATIVE_TEXT
                || role == FileParseArtifactRole.ARCHIVE_MEMBER;
    }

    public static String key(Long requestId, Long unitId, String planDigest) {
        return KEY_PREFIX + requestId + "/" + unitId + "/" + planDigest;
    }

    public static boolean protectsKey(String key) {
        return key != null && key.matches(KEY_PREFIX + "[1-9][0-9]{0,18}/[1-9][0-9]{0,18}/[a-f0-9]{64}");
    }

    private static void requireStage(FileParseStorageProof execution) {
        if (execution == null || execution.stage() == null || execution.unit() != null)
            throw new IllegalArgumentException("Exact formal preprocessing stage required");
    }
}
