package io.saasforge.notification.application.context;

import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.SecurityContext;

import java.util.Map;
import java.util.Objects;

public record NotificationContextEnrichmentContext(
        SecurityContext context,
        String triggerId,
        MessageTriggerKey triggerKey,
        String bizType,
        String bizId,
        Map<String, String> variables,
        NotificationContextEnrichmentBinding binding
) {

    public NotificationContextEnrichmentContext {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(triggerKey, "triggerKey must not be null");
        Objects.requireNonNull(binding, "binding must not be null");
        variables = variables == null ? Map.of() : Map.copyOf(variables);
    }
}
