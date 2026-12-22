package io.saasforge.file.application;

import java.util.Arrays;
import java.util.Objects;

public record FileContentResult(
        String fileCode,
        String filename,
        String contentType,
        Long sizeBytes,
        byte[] bytes
) {

    public FileContentResult {
        requireText(fileCode, "fileCode must not be blank");
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        Objects.requireNonNull(sizeBytes, "sizeBytes must not be null");
        Objects.requireNonNull(bytes, "bytes must not be null");
        bytes = Arrays.copyOf(bytes, bytes.length);
    }

    @Override
    public byte[] bytes() {
        return Arrays.copyOf(bytes, bytes.length);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
