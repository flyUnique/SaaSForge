package io.saasforge.notification.application.context;

import io.saasforge.error.ErrorType;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.port.NotificationContextEnricherPort;
import io.saasforge.security.SecurityContext;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class NotificationContextEnricherCatalog {

    private final Map<String, NotificationContextEnricherPort> enrichersByType;
    private final List<NotificationContextEnrichmentDefinition> definitions;

    public NotificationContextEnricherCatalog(List<NotificationContextEnricherPort> enrichers) {
        Map<String, NotificationContextEnricherPort> indexed = new LinkedHashMap<>();
        for (NotificationContextEnricherPort enricher : enrichers == null ? List.<NotificationContextEnricherPort>of() : enrichers) {
            NotificationContextEnricherPort nonNull = Objects.requireNonNull(enricher, "enricher must not be null");
            NotificationContextEnrichmentDefinition definition = Objects.requireNonNull(
                    nonNull.definition(),
                    "context enricher definition must not be null"
            );
            NotificationContextEnricherPort existing = indexed.putIfAbsent(definition.enricherType(), nonNull);
            if (existing != null) {
                throw new IllegalStateException("duplicate context enricher type: " + definition.enricherType());
            }
        }
        enrichersByType = Map.copyOf(indexed);
        definitions = indexed.values().stream()
                .map(NotificationContextEnricherPort::definition)
                .sorted(Comparator.comparing(NotificationContextEnrichmentDefinition::sourceModule)
                        .thenComparing(NotificationContextEnrichmentDefinition::enricherType))
                .toList();
    }

    public List<NotificationContextEnrichmentDefinition> definitions() {
        return definitions;
    }

    public List<NotificationContextEnrichmentDefinition> definitionsForTrigger(String triggerCode) {
        return definitions.stream()
                .filter(definition -> definition.applicableTriggerCodes().isEmpty()
                        || definition.applicableTriggerCodes().contains(triggerCode))
                .toList();
    }

    public Map<String, NotificationContextEnrichmentVariable> validateAndVariables(
            MessageTriggerKey triggerKey,
            Map<String, EventFieldDefinition> triggerFields,
            List<NotificationContextEnrichmentBinding> bindings
    ) {
        Objects.requireNonNull(triggerKey, "triggerKey must not be null");
        Map<String, EventFieldDefinition> fields = triggerFields == null ? Map.of() : triggerFields;
        Map<String, NotificationContextEnrichmentVariable> selectedVariables = new LinkedHashMap<>();
        Set<String> occupiedNames = new LinkedHashSet<>(fields.keySet());
        for (NotificationContextEnrichmentBinding binding : bindings == null
                ? List.<NotificationContextEnrichmentBinding>of()
                : bindings) {
            NotificationContextEnrichmentDefinition definition = requireDefinition(binding.enricherType());
            validateTriggerApplicability(triggerKey, definition);
            validateIdField(binding, definition, fields);
            Map<String, NotificationContextEnrichmentVariable> variablesByName = variablesByName(definition);
            for (String variableName : binding.variables()) {
                NotificationContextEnrichmentVariable variable = variablesByName.get(variableName);
                if (variable == null) {
                    throw badRequest(
                            "NOTIFICATION_CONTEXT_ENRICHMENT_VARIABLE_UNKNOWN",
                            "context enrichment variable is unknown: " + variableName
                    );
                }
                if (!occupiedNames.add(variable.variableName())) {
                    throw badRequest(
                            "NOTIFICATION_CONTEXT_ENRICHMENT_VARIABLE_CONFLICT",
                            "context enrichment variable conflicts: " + variable.variableName()
                    );
                }
                selectedVariables.put(variable.variableName(), variable);
            }
        }
        return Map.copyOf(selectedVariables);
    }

    public Map<String, String> enrich(
            SecurityContext securityContext,
            String triggerId,
            MessageTriggerKey triggerKey,
            String bizType,
            String bizId,
            Map<String, String> variables,
            List<NotificationContextEnrichmentBinding> bindings
    ) {
        Map<String, String> merged = new LinkedHashMap<>(variables == null ? Map.of() : variables);
        for (NotificationContextEnrichmentBinding binding : bindings == null
                ? List.<NotificationContextEnrichmentBinding>of()
                : bindings) {
            NotificationContextEnricherPort enricher = requireEnricher(binding.enricherType());
            String idValue = merged.get(binding.idField());
            if (idValue == null || idValue.isBlank()) {
                throw badRequest(
                        "NOTIFICATION_CONTEXT_ENRICHMENT_FIELD_MISSING",
                        "context enrichment id field is missing: " + binding.idField()
                );
            }
            Map<String, String> enriched = enricher.enrich(new NotificationContextEnrichmentContext(
                    securityContext,
                    triggerId,
                    triggerKey,
                    bizType,
                    bizId,
                    Map.copyOf(merged),
                    binding
            ));
            Map<String, String> selected = selectVariables(binding, enriched);
            for (Map.Entry<String, String> entry : selected.entrySet()) {
                if (merged.containsKey(entry.getKey())) {
                    throw badRequest(
                            "NOTIFICATION_CONTEXT_ENRICHMENT_VARIABLE_CONFLICT",
                            "context enrichment variable conflicts: " + entry.getKey()
                    );
                }
                if (entry.getValue() != null) {
                    merged.put(entry.getKey(), entry.getValue());
                }
            }
        }
        return Map.copyOf(merged);
    }

    private NotificationContextEnrichmentDefinition requireDefinition(String enricherType) {
        return requireEnricher(enricherType).definition();
    }

    private NotificationContextEnricherPort requireEnricher(String enricherType) {
        NotificationContextEnricherPort enricher = enrichersByType.get(enricherType);
        if (enricher == null) {
            throw badRequest(
                    "NOTIFICATION_CONTEXT_ENRICHER_UNKNOWN",
                    "context enricher is unknown: " + enricherType
            );
        }
        return enricher;
    }

    private static void validateTriggerApplicability(
            MessageTriggerKey triggerKey,
            NotificationContextEnrichmentDefinition definition
    ) {
        if (!definition.applicableTriggerCodes().isEmpty()
                && !definition.applicableTriggerCodes().contains(triggerKey.code())) {
            throw badRequest(
                    "NOTIFICATION_CONTEXT_ENRICHMENT_TRIGGER_INVALID",
                    "context enricher is not applicable to trigger: " + definition.enricherType()
            );
        }
    }

    private static void validateIdField(
            NotificationContextEnrichmentBinding binding,
            NotificationContextEnrichmentDefinition definition,
            Map<String, EventFieldDefinition> fields
    ) {
        if (binding.idField() == null || binding.idField().isBlank()) {
            throw badRequest(
                    "NOTIFICATION_CONTEXT_ENRICHMENT_FIELD_REQUIRED",
                    "context enrichment idField is required"
            );
        }
        EventFieldDefinition field = fields.get(binding.idField());
        if (field == null || field.sensitive()) {
            throw badRequest(
                    "NOTIFICATION_CONTEXT_ENRICHMENT_FIELD_INVALID",
                    "context enrichment idField is not available: " + binding.idField()
            );
        }
        if (!definition.requiredFields().isEmpty() && !definition.requiredFields().contains(binding.idField())) {
            throw badRequest(
                    "NOTIFICATION_CONTEXT_ENRICHMENT_FIELD_INVALID",
                    "context enrichment idField is not accepted: " + binding.idField()
            );
        }
        for (String requiredField : definition.requiredFields()) {
            if (!binding.idField().equals(requiredField) && !fields.containsKey(requiredField)) {
                throw badRequest(
                        "NOTIFICATION_CONTEXT_ENRICHMENT_FIELD_INVALID",
                        "context enrichment required field is not available: " + requiredField
                );
            }
        }
    }

    private static Map<String, NotificationContextEnrichmentVariable> variablesByName(
            NotificationContextEnrichmentDefinition definition
    ) {
        return definition.variables().stream()
                .collect(Collectors.toMap(
                        NotificationContextEnrichmentVariable::variableName,
                        Function.identity(),
                        (left, right) -> left,
                        LinkedHashMap::new
                ));
    }

    private static Map<String, String> selectVariables(
            NotificationContextEnrichmentBinding binding,
            Map<String, String> enriched
    ) {
        Map<String, String> selected = new LinkedHashMap<>();
        Map<String, String> source = enriched == null ? Map.of() : enriched;
        for (String variableName : binding.variables()) {
            if (source.containsKey(variableName)) {
                selected.put(variableName, source.get(variableName));
            }
        }
        return selected;
    }

    private static NotificationException badRequest(String errorCode, String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, errorCode, message);
    }
}
