package io.saasforge.fileparsing.core.workspace;

import java.time.Instant;
import java.util.Map;

public record FileParseInputItem(
        Long inputItemId,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long parentInputItemId,
        FileParseInputSourceKind sourceKind,
        String fileCode,
        String clientFileId,
        String originalFilenameSafe,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        String memberPathSafe,
        int itemOrder,
        FileParseInputItemState state,
        Map<String, Object> safeSummary,
        String createdByType,
        Long createdById,
        Instant createdAt
) {

    public FileParseInputItem {
        requireId(inputItemId, "inputItemId");
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        if (parentInputItemId != null) {
            requireId(parentInputItemId, "parentInputItemId");
        }
        if (sourceKind == null) {
            throw new IllegalArgumentException("sourceKind must not be null");
        }
        requireText(fileCode, "fileCode");
        requireText(contentType, "contentType");
        requireText(checksumSha256, "checksumSha256");
        if (sizeBytes < 0 || itemOrder < 0) {
            throw new IllegalArgumentException("sizeBytes and itemOrder must not be negative");
        }
        if (state == null) {
            throw new IllegalArgumentException("state must not be null");
        }
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        requireText(createdByType, "createdByType");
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
