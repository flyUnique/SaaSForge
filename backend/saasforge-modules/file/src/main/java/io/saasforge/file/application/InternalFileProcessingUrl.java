package io.saasforge.file.application;

import java.net.URI;
import java.time.Instant;

public record InternalFileProcessingUrl(URI url, String filename, String contentType, Instant expiresAt, Long bindingId) {
    public InternalFileProcessingUrl(URI url, String filename, String contentType, Instant expiresAt) {
        this(url, filename, contentType, expiresAt, null);
    }
}
