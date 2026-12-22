package io.saasforge.notification.application.templateroute;

import io.saasforge.notification.domain.MessageChannel;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record MessageTemplateRouteStrategyDefinition(
        String strategyType,
        String displayName,
        String description,
        String sourceModule,
        List<MessageChannel> supportedChannels,
        Map<String, Object> defaultConfigPayload
) {

    public MessageTemplateRouteStrategyDefinition {
        strategyType = requireText(strategyType, "strategyType");
        displayName = requireText(displayName, "displayName");
        description = description == null ? "" : description;
        sourceModule = requireText(sourceModule, "sourceModule");
        supportedChannels = supportedChannels == null ? List.of() : List.copyOf(supportedChannels);
        defaultConfigPayload = defaultConfigPayload == null ? Map.of() : Map.copyOf(defaultConfigPayload);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return Objects.requireNonNull(value, fieldName + " must not be null").trim();
    }
}
