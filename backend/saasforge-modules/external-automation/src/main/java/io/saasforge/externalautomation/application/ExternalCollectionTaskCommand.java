package io.saasforge.externalautomation.application;

import io.saasforge.security.SecurityContext;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ExternalCollectionTaskCommand(
        SecurityContext context,
        String siteCode,
        String operationCode,
        String operationVersion,
        Long externalSiteAccountId,
        Map<String, Object> parameters,
        Map<String, Object> executionOptions,
        String bizType,
        String bizId,
        String idempotencyKey
) {
    public ExternalCollectionTaskCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        siteCode = requireText(siteCode, "siteCode");
        operationCode = requireText(operationCode, "operationCode");
        operationVersion = requireText(operationVersion, "operationVersion");
        parameters = immutableCopy(parameters);
        executionOptions = immutableCopy(executionOptions);
        bizType = requireText(bizType, "bizType");
        bizId = requireText(bizId, "bizId");
    }

    private static Map<String, Object> immutableCopy(Map<String, Object> value) {
        if (value == null || value.isEmpty()) {
            return Map.of();
        }
        return java.util.Collections.unmodifiableMap(new LinkedHashMap<>(value));
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
