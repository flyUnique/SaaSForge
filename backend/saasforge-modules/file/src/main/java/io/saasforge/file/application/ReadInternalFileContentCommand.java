package io.saasforge.file.application;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public record ReadInternalFileContentCommand(
        Long tenantId,
        String fileCode,
        String purpose,
        Set<String> allowedContentTypes,
        ExpectedFileBinding expectedBinding
) {

    public ReadInternalFileContentCommand(
            Long tenantId,
            String fileCode,
            String purpose,
            Set<String> allowedContentTypes
    ) {
        this(tenantId, fileCode, purpose, allowedContentTypes, null);
    }

    public ReadInternalFileContentCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        requireText(fileCode, "fileCode must not be blank");
        requireText(purpose, "purpose must not be blank");
        Set<String> requestedContentTypes = new LinkedHashSet<>(Objects.requireNonNull(
                allowedContentTypes,
                "allowedContentTypes must not be null"
        ));
        if (requestedContentTypes.isEmpty() || requestedContentTypes.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException("allowedContentTypes must not be empty or blank");
        }
        allowedContentTypes = Set.copyOf(requestedContentTypes);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
