package io.saasforge.file.application;

public record InternalFileUploadResult(String fileCode, java.time.Instant expiresAt, long maximumBytes) {
}
