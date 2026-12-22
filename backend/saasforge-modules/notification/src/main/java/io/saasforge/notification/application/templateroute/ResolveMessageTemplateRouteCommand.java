package io.saasforge.notification.application.templateroute;

import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.recipient.ResolvedMessageRecipient;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.SecurityContext;

import java.util.Map;
import java.util.Objects;

public record ResolveMessageTemplateRouteCommand(
        SecurityContext context,
        String triggerId,
        MessageTriggerKey triggerKey,
        String bizType,
        String bizId,
        TemplateBinding binding,
        ResolvedMessageRecipient recipient,
        Map<String, String> variables,
        Map<String, Object> configPayload
) {

    public ResolveMessageTemplateRouteCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(binding, "binding must not be null");
        Objects.requireNonNull(recipient, "recipient must not be null");
        variables = variables == null ? Map.of() : Map.copyOf(variables);
        configPayload = configPayload == null ? Map.of() : Map.copyOf(configPayload);
    }
}
