package io.saasforge.dataexchange.application.file;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

public record InternalFileHandle(
        URI url,
        String filename,
        String contentType,
        Instant expiresAt
) {
    public InternalFileHandle {
        Objects.requireNonNull(url, "url must not be null");
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
