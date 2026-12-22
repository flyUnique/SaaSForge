package io.saasforge.notification.port;

import java.util.Objects;

public record EmailAttachmentFileReference(
        Format format,
        String value
) {

    public enum Format {
        FILE_CODE,
        FILE_ID
    }

    public EmailAttachmentFileReference {
        Objects.requireNonNull(format, "format must not be null");
        requireText(value, "value must not be blank");
    }

    public static EmailAttachmentFileReference fileCode(String fileCode) {
        return new EmailAttachmentFileReference(Format.FILE_CODE, fileCode);
    }

    public static EmailAttachmentFileReference fileId(String fileId) {
        return new EmailAttachmentFileReference(Format.FILE_ID, fileId);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
