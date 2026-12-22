package io.saasforge.fileparsing.port;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

public record ResolvedFileParseInputArtifact(
        String fileCode,
        String artifactRole,
        String filename,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        URI processingUrl,
        Instant processingUrlExpiresAt
) {

    public ResolvedFileParseInputArtifact {
        fileCode = requireText(fileCode, "fileCode");
        artifactRole = requireText(artifactRole, "artifactRole");
        filename = requireText(filename, "filename");
        contentType = requireText(contentType, "contentType");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        checksumSha256 = requireDigest(checksumSha256);
        processingUrl = Objects.requireNonNull(processingUrl, "processingUrl must not be null");
        processingUrlExpiresAt = Objects.requireNonNull(
                processingUrlExpiresAt,
                "processingUrlExpiresAt must not be null"
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static String requireDigest(String value) {
        String digest = requireText(value, "checksumSha256");
        if (!digest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("checksumSha256 must be 64 lowercase hex characters");
        }
        return digest;
    }
}
