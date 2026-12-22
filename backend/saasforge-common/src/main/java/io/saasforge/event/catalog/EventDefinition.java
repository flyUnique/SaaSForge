package io.saasforge.event.catalog;

import java.util.List;
import java.util.Map;

public record EventDefinition(
        String eventType,
        String displayName,
        String description,
        String sourceModule,
        String aggregateType,
        int schemaVersion,
        boolean notificationTriggerable,
        Map<String, EventFieldDefinition> fields,
        List<String> recommendedStrategyTypes,
        Map<String, String> sampleVariables
) {
    public EventDefinition(
            String eventType,
            String displayName,
            String description,
            String sourceModule,
            String aggregateType,
            int schemaVersion,
            boolean notificationTriggerable,
            Map<String, EventFieldDefinition> fields
    ) {
        this(
                eventType,
                displayName,
                description,
                sourceModule,
                aggregateType,
                schemaVersion,
                notificationTriggerable,
                fields,
                List.of(),
                Map.of()
        );
    }

    public EventDefinition {
        if (eventType == null || !eventType.matches("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+")) {
            throw new IllegalArgumentException("invalid eventType: " + eventType);
        }
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be positive");
        }
        fields = Map.copyOf(fields);
        recommendedStrategyTypes = recommendedStrategyTypes == null
                ? List.of()
                : List.copyOf(recommendedStrategyTypes);
        sampleVariables = sampleVariables == null ? Map.of() : Map.copyOf(sampleVariables);
        fields.forEach((key, field) -> {
            if (!key.equals(field.fieldName())) {
                throw new IllegalArgumentException("field key must match fieldName: " + key);
            }
        });
    }
}
