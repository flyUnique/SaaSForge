package io.saasforge.notification.application.recipient;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;

public record ResolveMessageRecipientsCommand(
        SecurityContext context,
        String triggerId,
        MessageTriggerKey triggerKey,
        String bizType,
        String bizId,
        Map<String, String> variables,
        List<MessageChannel> requestedChannels,
        Map<String, Object> configPayload
) {

    public ResolveMessageRecipientsCommand {
        variables = variables == null ? Map.of() : Map.copyOf(variables);
        requestedChannels = requestedChannels == null ? List.of() : List.copyOf(requestedChannels);
        configPayload = configPayload == null ? Map.of() : Map.copyOf(configPayload);
    }
}
