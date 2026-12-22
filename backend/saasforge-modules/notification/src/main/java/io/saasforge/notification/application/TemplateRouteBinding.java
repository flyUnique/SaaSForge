package io.saasforge.notification.application;

import java.util.Objects;

public record TemplateRouteBinding(
        String routeKey,
        String templateCode
) {

    public TemplateRouteBinding {
        routeKey = requireText(routeKey, "routeKey");
        templateCode = requireText(templateCode, "templateCode");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return Objects.requireNonNull(value, fieldName + " must not be null").trim();
    }
}
