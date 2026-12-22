package io.saasforge.file.port;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

public record PresignedAccessResponse(
        URI url,
        String method,
        Map<String, String> headers,
        Instant expiresAt
) {
}
