package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.business.FileParseSourceBinding;

import java.util.Objects;

public record DescribeFileParseSourceInputCommand(
        Long tenantId,
        Long sourceAppId,
        String fileCode,
        FileParseSourceBinding sourceBinding
) {

    public DescribeFileParseSourceInputCommand {
        tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        sourceAppId = Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        if (tenantId <= 0 || sourceAppId <= 0) throw new IllegalArgumentException("source scope IDs must be positive");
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
