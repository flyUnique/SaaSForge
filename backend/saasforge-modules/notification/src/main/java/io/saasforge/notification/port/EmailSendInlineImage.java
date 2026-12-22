package io.saasforge.notification.port;

import java.util.Objects;
import java.util.regex.Pattern;

public record EmailSendInlineImage(
        String cid,
        String fileCode,
        String filename,
        String contentType,
        Long sizeBytes,
        String checksumSha256,
        String bizType,
        String bizId,
        String bizRole
) {

    private static final Pattern CID = Pattern.compile("[A-Za-z0-9._-]{1,80}");

    public EmailSendInlineImage {
        if (cid == null || !CID.matcher(cid).matches()) {
            throw new IllegalArgumentException("cid is invalid");
        }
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
