package io.saasforge.notification.application.context;

import io.saasforge.event.catalog.EventFieldType;

import java.util.Objects;

public record NotificationContextEnrichmentVariable(
        String variableName,
        EventFieldType fieldType,
        boolean required,
        String description
) {

    public NotificationContextEnrichmentVariable {
        requireText(variableName, "variableName must not be blank");
        Objects.requireNonNull(fieldType, "fieldType must not be null");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
