package io.saasforge.notification.application.email;

public record EmailInlineImageSnapshot(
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
}
