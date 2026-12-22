package io.saasforge.file.application;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

public record FileAccessUrlResult(
        String fileCode,
        FileAccessAction action,
        URI url,
        String method,
        Map<String, String> headers,
        Instant expiresAt,
        String contentType,
        String filename
) {
}
