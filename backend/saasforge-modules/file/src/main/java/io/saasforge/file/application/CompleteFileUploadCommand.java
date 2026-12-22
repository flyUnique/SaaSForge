package io.saasforge.file.application;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record CompleteFileUploadCommand(
        SecurityContext context,
        String fileCode,
        String checksumSha256
) {
    public CompleteFileUploadCommand {
        Objects.requireNonNull(context, "context must not be null");
        requireText(fileCode, "fileCode must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
