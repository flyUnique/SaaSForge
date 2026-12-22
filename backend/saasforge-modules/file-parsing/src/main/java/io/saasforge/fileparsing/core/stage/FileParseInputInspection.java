package io.saasforge.fileparsing.core.stage;

public record FileParseInputInspection(
        String canonicalContentType,
        int pageCount,
        long maxPixelsPerPage,
        boolean locallyProcessable
) {

    public FileParseInputInspection {
        if (canonicalContentType == null || canonicalContentType.isBlank()) {
            throw new IllegalArgumentException("canonicalContentType must not be blank");
        }
        if (pageCount < 1) {
            throw new IllegalArgumentException("pageCount must be positive");
        }
        if (maxPixelsPerPage < 0) {
            throw new IllegalArgumentException("maxPixelsPerPage must not be negative");
        }
    }
}
