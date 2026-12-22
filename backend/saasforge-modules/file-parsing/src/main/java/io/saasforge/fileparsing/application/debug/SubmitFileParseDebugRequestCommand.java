package io.saasforge.fileparsing.application.debug;

import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;

public record SubmitFileParseDebugRequestCommand(
        SecurityContext context,
        String profileCode,
        String bizType,
        String bizId,
        List<InputFile> files,
        String idempotencyKey,
        int priority
) {

    public SubmitFileParseDebugRequestCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        profileCode = requireText(profileCode, "profileCode must not be blank");
        bizType = requireText(bizType, "bizType must not be blank");
        bizId = requireText(bizId, "bizId must not be blank");
        files = requireFiles(files);
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey must not be blank");
        if (context.sessionId() == null) {
            throw new IllegalArgumentException("context sessionId must not be null");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("priority must not be negative");
        }
    }

    public record InputFile(String fileCode, String clientFileId, String bizRole) {

        public InputFile {
            fileCode = requireText(fileCode, "fileCode must not be blank");
            clientFileId = optionalText(clientFileId);
            bizRole = requireText(bizRole, "bizRole must not be blank");
        }
    }

    private static List<InputFile> requireFiles(List<InputFile> values) {
        if (values == null || values.isEmpty()) {
            throw new IllegalArgumentException("files must not be empty");
        }
        return values.stream()
                .map(file -> Objects.requireNonNull(file, "files must not contain null"))
                .toList();
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    private static String optionalText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
