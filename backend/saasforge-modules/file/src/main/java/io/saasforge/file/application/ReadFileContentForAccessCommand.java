package io.saasforge.file.application;

import io.saasforge.security.SecurityContext;

import java.util.Objects;
import java.util.Set;

public record ReadFileContentForAccessCommand(
        SecurityContext context,
        String fileCode,
        FileAccessAction action,
        String bizType,
        String bizId,
        Set<String> allowedContentTypes
) {

    public ReadFileContentForAccessCommand {
        Objects.requireNonNull(context, "context must not be null");
        requireText(fileCode, "fileCode must not be blank");
        Objects.requireNonNull(action, "action must not be null");
        if (action != FileAccessAction.PREVIEW && action != FileAccessAction.DOWNLOAD) {
            throw new IllegalArgumentException("action must be PREVIEW or DOWNLOAD");
        }
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        Objects.requireNonNull(allowedContentTypes, "allowedContentTypes must not be null");
        if (allowedContentTypes.isEmpty()) {
            throw new IllegalArgumentException("allowedContentTypes must not be empty");
        }
        allowedContentTypes = Set.copyOf(allowedContentTypes);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
