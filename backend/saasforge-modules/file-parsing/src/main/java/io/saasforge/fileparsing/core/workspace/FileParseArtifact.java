package io.saasforge.fileparsing.core.workspace;

import java.time.Instant;
import java.util.Map;

public record FileParseArtifact(
        Long artifactId,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long inputItemId,
        Long stageReceiptId,
        FileParseArtifactRole artifactRole,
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
        String producedByType,
        Long producedById,
        String producedByRef,
        Instant createdAt
) {

    public FileParseArtifact {
        requireId(artifactId, "artifactId");
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        if (inputItemId != null) {
            requireId(inputItemId, "inputItemId");
        }
        if (stageReceiptId != null) {
            requireId(stageReceiptId, "stageReceiptId");
        }
        if (artifactRole == null) {
            throw new IllegalArgumentException("artifactRole must not be null");
        }
        requireText(fileCode, "fileCode");
        requireText(contentType, "contentType");
        requireText(checksumSha256, "checksumSha256");
        if (sizeBytes < 0 || (pageIndex != null && pageIndex < 0)
                || (width != null && width < 1) || (height != null && height < 1)) {
            throw new IllegalArgumentException("artifact dimensions and sizes must be valid");
        }
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        FileParseWorkspaceActorValidator.requireTrustedActor(producedByType, producedById, producedByRef);
        if (createdAt == null) {
            throw new IllegalArgumentException("createdAt must not be null");
        }
    }

    private static void requireId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
