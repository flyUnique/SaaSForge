package io.saasforge.fileparsing.core.business;

import java.util.Locale;

public record FileParseCandidateSourceReference(
        String sourceType,
        Long sourceId,
        Long inputItemId,
        String fileCode,
        Integer pageNumber,
        Integer groupPageNumber
) {

    public FileParseCandidateSourceReference {
        if (sourceType == null || sourceType.isBlank()) {
            throw new IllegalArgumentException("sourceType must not be blank");
        }
        sourceType = sourceType.trim().toUpperCase(Locale.ROOT);
        if (!sourceType.equals("INPUT") && !sourceType.equals("ARTIFACT")) {
            throw new IllegalArgumentException("sourceType must be INPUT or ARTIFACT");
        }
        requirePositive(sourceId, "sourceId");
        if (inputItemId != null) {
            requirePositive(inputItemId, "inputItemId");
        }
        if (fileCode == null || fileCode.isBlank() || !fileCode.equals(fileCode.trim())) {
            throw new IllegalArgumentException("fileCode must not be blank");
        }
        if (pageNumber != null && pageNumber < 1) {
            throw new IllegalArgumentException("pageNumber must be positive when present");
        }
        if (groupPageNumber != null && groupPageNumber < 1) {
            throw new IllegalArgumentException("groupPageNumber must be positive when present");
        }
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
