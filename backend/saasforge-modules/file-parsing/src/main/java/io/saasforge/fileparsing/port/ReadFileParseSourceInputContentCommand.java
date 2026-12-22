package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.business.FileParseSourceBinding;

import java.util.Objects;
import java.util.Set;

public record ReadFileParseSourceInputContentCommand(
        Long tenantId,
        Long sourceAppId,
        String fileCode,
        FileParseSourceBinding sourceBinding,
        String purpose,
        Set<String> allowedContentTypes
) {

    public ReadFileParseSourceInputContentCommand {
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        fileCode = requireText(fileCode, "fileCode");
        sourceBinding = Objects.requireNonNull(sourceBinding, "sourceBinding must not be null");
        purpose = requireText(purpose, "purpose");
        allowedContentTypes = Set.copyOf(Objects.requireNonNull(
                allowedContentTypes,
                "allowedContentTypes must not be null"
        ));
        if (allowedContentTypes.isEmpty()
                || allowedContentTypes.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException("allowedContentTypes must not be empty or blank");
        }
    }

    private static Long requireId(Long value, String fieldName) {
        Long id = Objects.requireNonNull(value, fieldName + " must not be null");
        if (id < 1) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return id;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
