package io.saasforge.dataexchange.application.file;

public record ArchivedExchangeFile(
        String fileCode,
        String filename,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        ExchangeFileRole role
) {
    public ArchivedExchangeFile {
        requireText(fileCode, "fileCode must not be blank");
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        requireText(checksumSha256, "checksumSha256 must not be blank");
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
