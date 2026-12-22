package io.saasforge.file.application;

import io.saasforge.security.AppContext;

import java.util.Objects;

public record AttachExistingForProcessingCommand(
        Long tenantId,
        String fileCode,
        ExpectedFileBinding sourceBinding,
        ExpectedFileBinding processingBinding,
        String purpose,
        AppContext appContext,
        String executionReference
) {

    public AttachExistingForProcessingCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        requireText(fileCode, "fileCode must not be blank");
        Objects.requireNonNull(sourceBinding, "sourceBinding must not be null");
        Objects.requireNonNull(processingBinding, "processingBinding must not be null");
        requireText(purpose, "purpose must not be blank");
        Objects.requireNonNull(appContext, "appContext must not be null");
        requireText(executionReference, "executionReference must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
