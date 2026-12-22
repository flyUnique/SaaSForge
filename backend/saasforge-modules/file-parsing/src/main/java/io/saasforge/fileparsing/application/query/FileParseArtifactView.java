package io.saasforge.fileparsing.application.query;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record FileParseArtifactView(
        Long artifactId,
        Long inputItemId,
        Long stageReceiptId,
        String artifactRole,
        String fileCode,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        Integer pageIndex,
        String pageLabel,
        Integer width,
        Integer height,
        boolean groupable,
        boolean restricted,
        Map<String, Object> safeSummary,
        Instant createdAt
) {

    public FileParseArtifactView {
        artifactId = Objects.requireNonNull(artifactId, "artifactId must not be null");
        artifactRole = requireText(artifactRole, "artifactRole");
        fileCode = requireText(fileCode, "fileCode");
        contentType = requireText(contentType, "contentType");
        checksumSha256 = requireText(checksumSha256, "checksumSha256");
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
