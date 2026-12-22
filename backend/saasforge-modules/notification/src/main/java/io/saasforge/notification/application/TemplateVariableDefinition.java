package io.saasforge.notification.application;

import io.saasforge.event.catalog.EventFieldType;

public record TemplateVariableDefinition(
        String variableName,
        EventFieldType fieldType,
        boolean required
) {
}
