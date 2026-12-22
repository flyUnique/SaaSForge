package io.saasforge.notification.application.context;

import java.util.List;
import java.util.Objects;

public record NotificationContextEnrichmentDefinition(
        String enricherType,
        String displayName,
        String description,
        String sourceModule,
        List<String> applicableTriggerCodes,
        List<String> requiredFields,
        List<NotificationContextEnrichmentVariable> variables
) {

    public NotificationContextEnrichmentDefinition {
        requireText(enricherType, "enricherType must not be blank");
        requireText(displayName, "displayName must not be blank");
        requireText(sourceModule, "sourceModule must not be blank");
        applicableTriggerCodes = applicableTriggerCodes == null ? List.of() : List.copyOf(applicableTriggerCodes);
        requiredFields = requiredFields == null ? List.of() : List.copyOf(requiredFields);
        variables = variables == null ? List.of() : List.copyOf(variables);
        variables.forEach(variable -> Objects.requireNonNull(variable, "variable must not be null"));
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
