package io.saasforge.file.application;

import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Reserve an internal upload's native identity and binding without opening storage or reading content. */
public record ReserveFileUploadCommand(SecurityContext context, String filename, String contentType, Long sizeBytes,
        String checksumSha256, String purpose, ExpectedFileBinding binding, FileVisibility visibility,
        FileSensitivityLevel sensitivity, String idempotencyKey) {
    public ReserveFileUploadCommand {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(binding, "binding");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(sensitivity, "sensitivity");
        contentType = FileContentTypeSupport.normalizeDeclared(contentType);
        if (filename == null || filename.isBlank() || filename.length() > 256 || filename.contains("/") || filename.contains("\\")
                || filename.chars().anyMatch(Character::isISOControl) || sizeBytes == null || sizeBytes < 0
                || checksumSha256 == null || !checksumSha256.matches("[0-9a-f]{64}") || purpose == null || purpose.isBlank()
                || idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128)
            throw new FileValidationException("Invalid reserved file metadata");
    }
}
