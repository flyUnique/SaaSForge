package io.saasforge.file.port;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

public record PresignedUploadResponse(
        URI uploadUrl,
        String uploadMethod,
        Map<String, String> headers,
        Instant expiresAt
) {
}
