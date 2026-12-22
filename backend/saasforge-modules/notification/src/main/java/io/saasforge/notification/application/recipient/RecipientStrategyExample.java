package io.saasforge.notification.application.recipient;

import java.util.Map;

public record RecipientStrategyExample(
        String title,
        String description,
        Map<String, Object> configPayload
) {
    public RecipientStrategyExample {
        configPayload = configPayload == null ? Map.of() : Map.copyOf(configPayload);
    }
}
