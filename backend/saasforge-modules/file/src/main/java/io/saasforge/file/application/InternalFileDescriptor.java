package io.saasforge.file.application;

import java.util.Objects;

public record InternalFileDescriptor(
        String fileCode,
        String filename,
        String contentType,
        Long sizeBytes,
        String checksumSha256
) {

    public InternalFileDescriptor {
        requireText(fileCode, "fileCode must not be blank");
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        Objects.requireNonNull(sizeBytes, "sizeBytes must not be null");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
