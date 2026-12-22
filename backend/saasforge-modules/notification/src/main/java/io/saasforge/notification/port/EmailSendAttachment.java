package io.saasforge.notification.port;

import java.util.Objects;

public record EmailSendAttachment(
        String fileCode,
        String filename,
        String contentType,
        Long sizeBytes,
        String checksumSha256,
        String bizType,
        String bizId,
        String bizRole
) {

    public EmailSendAttachment {
        requireText(fileCode, "fileCode must not be blank");
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        Objects.requireNonNull(sizeBytes, "sizeBytes must not be null");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(bizRole, "bizRole must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
