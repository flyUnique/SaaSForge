package io.saasforge.file.application;

import java.util.Objects;

public record DetachProcessingBindingCommand(
        Long tenantId,
        String fileCode,
        ExpectedFileBinding processingBinding,
        String purpose,
        io.saasforge.security.AppContext appContext,
        String executionReference
) {

    public DetachProcessingBindingCommand {
        Objects.requireNonNull(appContext, "appContext must not be null");
        requireText(executionReference, "executionReference must not be blank");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        requireText(fileCode, "fileCode must not be blank");
        Objects.requireNonNull(processingBinding, "processingBinding must not be null");
        requireText(purpose, "purpose must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
