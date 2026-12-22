package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.security.SecurityContext;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record TestMessageEventRuleCommand(
        SecurityContext context,
        MetadataScope ownerScope,
        Long ruleId,
        Map<String, String> variables,
        String bizType,
        String bizId,
        boolean liveSend,
        MessageChannel testChannel,
        TestMessageRecipient testRecipient,
        String testSignName
) {

    public TestMessageEventRuleCommand {
        java.util.Objects.requireNonNull(ownerScope, "ownerScope");
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(ruleId, "ruleId must not be null");
        variables = safeVariables(variables);
        if (testSignName != null && testSignName.isBlank()) {
            testSignName = null;
        } else if (testSignName != null) {
            testSignName = testSignName.trim();
        }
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
}
