package io.saasforge.event.action;

import io.saasforge.event.catalog.EventFieldDefinition;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record ActionDefinition(
        String actionCode,
        String displayName,
        String description,
        String sourceModule,
        ActionOutcome outcome,
        int schemaVersion,
        boolean notificationTriggerable,
        Map<String, EventFieldDefinition> fields,
        List<String> recommendedStrategyTypes,
        Map<String, String> sampleVariables
) {

    public ActionDefinition(
            String actionCode,
            String displayName,
            String description,
            String sourceModule,
            ActionOutcome outcome,
            int schemaVersion,
            boolean notificationTriggerable,
            Map<String, EventFieldDefinition> fields
    ) {
        this(
                actionCode,
                displayName,
                description,
                sourceModule,
                outcome,
                schemaVersion,
                notificationTriggerable,
                fields,
                List.of(),
                Map.of()
        );
    }

    public ActionDefinition {
        if (actionCode == null || !actionCode.matches("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+")) {
            throw new IllegalArgumentException("invalid actionCode: " + actionCode);
        }
        requireText(displayName, "displayName must not be blank");
        requireText(description, "description must not be blank");
        requireText(sourceModule, "sourceModule must not be blank");
        Objects.requireNonNull(outcome, "outcome must not be null");
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be positive");
        }
        fields = Map.copyOf(Objects.requireNonNull(fields, "fields must not be null"));
        recommendedStrategyTypes = recommendedStrategyTypes == null
                ? List.of()
                : List.copyOf(recommendedStrategyTypes);
        sampleVariables = sampleVariables == null ? Map.of() : Map.copyOf(sampleVariables);
        fields.forEach((key, field) -> {
            if (!key.equals(field.fieldName())) {
                throw new IllegalArgumentException("field key must match fieldName: " + key);
            }
            if (field.required() && field.sensitive()) {
                throw new IllegalArgumentException(
                        "action field cannot be both required and sensitive: " + field.fieldName()
                );
            }
        });
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
