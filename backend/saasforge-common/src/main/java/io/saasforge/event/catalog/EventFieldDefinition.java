package io.saasforge.event.catalog;

import java.util.Objects;

public record EventFieldDefinition(
        String fieldName,
        EventFieldType fieldType,
        boolean required,
        boolean conditionAllowed,
        boolean templateAllowed,
        boolean sensitive,
        String description
) {
    public EventFieldDefinition {
        if (fieldName == null || fieldName.isBlank()) {
            throw new IllegalArgumentException("fieldName must not be blank");
        }
        Objects.requireNonNull(fieldType, "fieldType must not be null");
        if (sensitive && (conditionAllowed || templateAllowed)) {
            throw new IllegalArgumentException(
                    "sensitive field cannot be used by condition or template: " + fieldName
            );
        }
    }
}
