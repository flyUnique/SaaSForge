package io.saasforge.fileparsing.core.stage;

import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.util.Objects;
import java.util.Set;

/** One prepared formal processor's read or signature for an exact page in its document group. */
public record FileParseAiStorageProof(
        FileParseStorageProof execution, Long groupId, Long artifactId, String fileCode, String contentType,
        long sizeBytes, String checksumSha256, Transfer transfer
) implements SystemFileStorageProof {
    public static final String PURPOSE = "file-parse-multimodal-ai";
    public static final Set<String> CONTENT_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    public enum Transfer { INLINE, URL }

    public FileParseAiStorageProof {
        Objects.requireNonNull(execution);
        Objects.requireNonNull(transfer);
        if (execution.stage() == null || groupId == null || groupId < 1 || artifactId == null || artifactId < 1
                || fileCode == null || fileCode.isBlank() || contentType == null || !CONTENT_TYPES.contains(contentType)
                || sizeBytes < 1 || checksumSha256 == null || !checksumSha256.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Exact formal AI image is required");
        }
    }

    public static FileParseAiStorageProof forPage(FileParseStorageProof execution, Long groupId,
            FileParseArtifact artifact, Transfer transfer) {
        if (!execution.tenantId().equals(artifact.tenantId()) || !execution.sourceAppId().equals(artifact.sourceAppId())
                || !execution.requestId().equals(artifact.requestId())
                || artifact.artifactRole() != FileParseArtifactRole.PREPROCESS_PAGE) {
            throw new IllegalArgumentException("Formal AI image scope differs from its execution");
        }
        return new FileParseAiStorageProof(execution, groupId, artifact.artifactId(), artifact.fileCode(), artifact.contentType(),
                artifact.sizeBytes(), artifact.checksumSha256(), transfer);
    }

    public boolean matchesContent(String code, String type, Long size, String digest) {
        return fileCode.equals(code) && contentType.equals(type) && Long.valueOf(sizeBytes).equals(size)
                && checksumSha256.equals(digest);
    }
}
