package io.saasforge.file.application;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

public record PresignedFileUploadResult(
        String fileCode,
        String uploadMethod,
        URI uploadUrl,
        Map<String, String> headers,
        Instant expiresAt,
        Long maxSizeBytes
) {
}
