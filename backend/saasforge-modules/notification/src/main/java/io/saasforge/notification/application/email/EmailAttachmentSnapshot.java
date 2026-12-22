package io.saasforge.notification.application.email;

public record EmailAttachmentSnapshot(
        String source,
        String fileCode,
        String filename,
        String contentType,
        Long sizeBytes,
        String checksumSha256,
        boolean required,
        String bizType,
        String bizId,
        String bizRole,
        String resolutionStatus,
        String errorCode
) {
}
