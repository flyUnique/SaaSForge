package io.saasforge.notification.port;

import java.util.Arrays;
import java.util.Objects;

public record EmailAttachmentContent(
        String fileCode,
        String filename,
        String contentType,
        Long sizeBytes,
        String checksumSha256,
        byte[] bytes
) {

    public EmailAttachmentContent {
        requireText(fileCode, "fileCode must not be blank");
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        Objects.requireNonNull(sizeBytes, "sizeBytes must not be null");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        bytes = Arrays.copyOf(Objects.requireNonNull(bytes, "bytes must not be null"), bytes.length);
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
