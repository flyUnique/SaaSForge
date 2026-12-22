package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;

import java.util.Map;
import java.util.Objects;

public record FileParseInputItemWrite(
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
        Long createdById
) {

    public FileParseInputItemWrite {
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        if (parentInputItemId != null) {
            requireId(parentInputItemId, "parentInputItemId");
        }
        sourceKind = Objects.requireNonNull(sourceKind, "sourceKind must not be null");
        fileCode = requireText(fileCode, "fileCode");
        originalFilenameSafe = optionalText(originalFilenameSafe, "originalFilenameSafe");
        contentType = requireText(contentType, "contentType");
        checksumSha256 = requireText(checksumSha256, "checksumSha256");
        memberPathSafe = optionalText(memberPathSafe, "memberPathSafe");
        if (sizeBytes < 0 || itemOrder < 0) {
            throw new IllegalArgumentException("sizeBytes and itemOrder must not be negative");
        }
        state = Objects.requireNonNull(state, "state must not be null");
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        createdByType = requireText(createdByType, "createdByType");
    }

    private static void requireId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String optionalText(String value, String name) {
        if (value != null && (value.isBlank() || !value.equals(value.trim()))) {
            throw new IllegalArgumentException(name + " must not be blank when present");
        }
        return value;
    }
}
