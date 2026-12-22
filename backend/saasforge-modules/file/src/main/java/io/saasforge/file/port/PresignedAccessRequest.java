package io.saasforge.file.port;

import io.saasforge.file.application.FileAccessAction;

import java.time.Instant;

public record PresignedAccessRequest(
        String fileCode,
        String objectKey,
        String filename,
        String contentType,
        FileAccessAction action,
        Instant expiresAt
) {
}
