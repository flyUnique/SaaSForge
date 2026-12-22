package io.saasforge.file.application;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record CreateFileAccessUrlCommand(
        SecurityContext context,
        String fileCode,
        FileAccessAction action,
        String bizType,
        String bizId
) {
    public CreateFileAccessUrlCommand {
        Objects.requireNonNull(context, "context must not be null");
        requireText(fileCode, "fileCode must not be blank");
        Objects.requireNonNull(action, "action must not be null");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
