package io.saasforge.fileparsing.application.request;

import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;

import java.util.Locale;
import java.util.Objects;

public record SubmitFileParseInputItemCommand(
        String fileCode,
        String clientFileId,
        String safeFilename,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        int itemOrder,
        FileParseInputSourceKind sourceKind,
        FileParseSourceBinding sourceBinding
) {

    public SubmitFileParseInputItemCommand(
            String fileCode,
            String clientFileId,
            String safeFilename,
            String contentType,
            long sizeBytes,
            String checksumSha256,
            int itemOrder,
            FileParseInputSourceKind sourceKind
    ) {
        this(
                fileCode,
                clientFileId,
                safeFilename,
                contentType,
                sizeBytes,
                checksumSha256,
                itemOrder,
                sourceKind,
                null
        );
    }

    public SubmitFileParseInputItemCommand {
        fileCode = requireText(fileCode, "fileCode");
        clientFileId = optionalText(clientFileId);
        safeFilename = requireText(safeFilename, "safeFilename");
        contentType = requireText(contentType, "contentType").toLowerCase(Locale.ROOT);
        checksumSha256 = requireDigest(checksumSha256);
        sourceKind = Objects.requireNonNull(sourceKind, "sourceKind must not be null");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        if (itemOrder < 0) {
            throw new IllegalArgumentException("itemOrder must not be negative");
        }
    }

    private static String optionalText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static String requireDigest(String value) {
        String digest = requireText(value, "checksumSha256").toLowerCase(Locale.ROOT);
        if (!digest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("checksumSha256 must be 64 lowercase hex characters");
        }
        return digest;
    }
}
