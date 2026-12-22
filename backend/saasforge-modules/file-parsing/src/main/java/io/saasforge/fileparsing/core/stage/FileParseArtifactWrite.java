package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.util.Map;
import java.util.Objects;

public record FileParseArtifactWrite(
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
        String producedByRef
) {

    public FileParseArtifactWrite {
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        if (inputItemId != null) {
            requireId(inputItemId, "inputItemId");
        }
        if (stageReceiptId != null) {
            requireId(stageReceiptId, "stageReceiptId");
        }
        artifactRole = Objects.requireNonNull(artifactRole, "artifactRole must not be null");
        fileCode = requireText(fileCode, "fileCode");
        contentType = requireText(contentType, "contentType");
        checksumSha256 = requireText(checksumSha256, "checksumSha256");
        if (sizeBytes < 0
                || (pageIndex != null && pageIndex < 0)
                || (width != null && width < 1)
                || (height != null && height < 1)) {
            throw new IllegalArgumentException("artifact dimensions and sizes must be valid");
        }
        pageLabel = optionalText(pageLabel, "pageLabel");
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        producedByType = requireText(producedByType, "producedByType");
        producedByRef = optionalText(producedByRef, "producedByRef");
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
