package io.saasforge.notification.application;

import java.util.Map;
import java.util.Objects;

public record TemplateRouteStrategyBinding(
        String strategyType,
        Boolean required,
        Map<String, Object> configPayload
) {

    public TemplateRouteStrategyBinding {
        strategyType = requireText(strategyType, "strategyType");
        required = required == null ? Boolean.TRUE : required;
        configPayload = configPayload == null ? Map.of() : Map.copyOf(configPayload);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return Objects.requireNonNull(value, fieldName + " must not be null").trim();
    }
}
