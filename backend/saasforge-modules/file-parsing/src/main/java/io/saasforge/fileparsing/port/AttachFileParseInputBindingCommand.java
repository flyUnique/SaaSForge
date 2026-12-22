package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.business.FileParseSourceBinding;

import java.util.Objects;

public record AttachFileParseInputBindingCommand(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        String fileCode,
        FileParseSourceBinding sourceBinding
) {

    public AttachFileParseInputBindingCommand {
        tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        sourceAppId = Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        requestId = Objects.requireNonNull(requestId, "requestId must not be null");
        if (tenantId < 1 || sourceAppId < 1 || requestId < 1) {
            throw new IllegalArgumentException("tenantId, sourceAppId, and requestId must be positive");
        }
        fileCode = requireText(fileCode, "fileCode must not be blank");
        sourceBinding = Objects.requireNonNull(sourceBinding, "sourceBinding must not be null");
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }
}
