package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.SecurityContext;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record CreateNotificationFromTriggerCommand(
        SecurityContext context,
        String triggerId,
        MessageTriggerKey triggerKey,
        String bizType,
        String bizId,
        Map<String, String> variables,
        String idempotencyKey,
        java.time.Instant secretExpiresAt
) {

    public CreateNotificationFromTriggerCommand(
            SecurityContext context,
            String triggerId,
            MessageTriggerKey triggerKey,
            String bizType,
            String bizId,
            Map<String, String> variables
    ) {
        this(context, triggerId, triggerKey, bizType, bizId, variables, null);
    }

    public CreateNotificationFromTriggerCommand(SecurityContext context, String triggerId, MessageTriggerKey triggerKey,
            String bizType, String bizId, Map<String, String> variables, String idempotencyKey) {
        this(context, triggerId, triggerKey, bizType, bizId, variables, idempotencyKey, null);
    }

    public CreateNotificationFromTriggerCommand {
        Objects.requireNonNull(context, "context must not be null");
        if (triggerId == null || triggerId.isBlank()) {
            throw new IllegalArgumentException("triggerId must not be blank");
        }
        Objects.requireNonNull(triggerKey, "triggerKey must not be null");
        variables = safeVariables(variables);
        idempotencyKey = normalizeOptional(idempotencyKey);
    }

    private static Map<String, String> safeVariables(Map<String, String> variables) {
        if (variables == null || variables.isEmpty()) {
            return Map.of();
        }
        Map<String, String> safe = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) variables).entrySet()) {
            if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                throw new IllegalArgumentException("variable name must be a non-blank string");
            }
            if (!(entry.getValue() instanceof String value)) {
                throw new IllegalArgumentException("variable value must be a string: " + key);
            }
            safe.put(key, value);
        }
        return Map.copyOf(safe);
    }

    private static String normalizeOptional(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
