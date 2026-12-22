package io.saasforge.fileparsing.port;

import java.util.Objects;

public record FileParseDispatchScope(
        Long tenantId,
        Long sourceAppId
) {

    public FileParseDispatchScope {
        tenantId = requirePositive(tenantId, "tenantId");
        sourceAppId = requirePositive(sourceAppId, "sourceAppId");
    }

    private static Long requirePositive(Long value, String fieldName) {
        Objects.requireNonNull(value, fieldName + " must not be null");
        if (value < 1) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }
}
