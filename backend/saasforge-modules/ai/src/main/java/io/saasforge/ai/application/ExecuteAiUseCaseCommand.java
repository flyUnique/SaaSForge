package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;
import io.saasforge.security.SecurityContext;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ExecuteAiUseCaseCommand(
        SecurityContext context,
        String useCaseCode,
        Map<String, JsonNode> variables,
        String bizType,
        String bizId,
        String idempotencyKey
) {

    public ExecuteAiUseCaseCommand {
        Objects.requireNonNull(context, "context must not be null");
        useCaseCode = requireText(useCaseCode, "useCaseCode");
        variables = immutableVariables(variables);
        bizType = normalize(bizType);
        bizId = normalize(bizId);
        if ((bizType == null) != (bizId == null)) {
            throw new IllegalArgumentException("bizType and bizId must be supplied together");
        }
        idempotencyKey = normalize(idempotencyKey);
    }

    private static Map<String, JsonNode> immutableVariables(Map<String, JsonNode> variables) {
        Objects.requireNonNull(variables, "variables must not be null");
        LinkedHashMap<String, JsonNode> copied = new LinkedHashMap<>();
        variables.forEach((name, value) -> {
            String normalizedName = requireText(name, "variable name");
            if (value == null) {
                throw new IllegalArgumentException("variable value must not be null");
            }
            copied.put(normalizedName, value.deepCopy());
        });
        return Map.copyOf(copied);
    }

    private static String requireText(String value, String fieldName) {
        String normalized = normalize(value);
        if (normalized == null) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return normalized;
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }
}
