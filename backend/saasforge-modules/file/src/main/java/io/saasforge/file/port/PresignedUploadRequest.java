package io.saasforge.file.port;

import java.time.Instant;

public record PresignedUploadRequest(
        String fileCode,
        String objectKey,
        String contentType,
        Long sizeBytes,
        String checksumSha256,
        Instant expiresAt
) {
}
