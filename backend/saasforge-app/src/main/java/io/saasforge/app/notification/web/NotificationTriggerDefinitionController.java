package io.saasforge.app.notification.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.action.ActionDefinition;
import io.saasforge.event.action.ActionOutcome;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.notification.application.context.NotificationContextEnrichmentDefinition;
import io.saasforge.notification.application.context.NotificationContextEnrichmentVariable;
import io.saasforge.notification.application.context.NotificationContextEnricherCatalog;
import io.saasforge.notification.domain.MessageTriggerKind;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

@RestController
@RequestMapping("/api/v1/notifications/trigger-definitions")
@RequirePrincipal(PrincipalType.SYS_USER)
public class NotificationTriggerDefinitionController {

    private static final String RESOURCE_CODE = "notification:message";
    private static final String READ_PERMISSION_CODE = "notification:message:read";

    private static final Comparator<TriggerDefinitionResponse> DEFINITION_ORDER = Comparator
            .comparing((TriggerDefinitionResponse definition) -> definition.kind().name())
            .thenComparing(TriggerDefinitionResponse::sourceModule)
            .thenComparing(TriggerDefinitionResponse::code)
            .thenComparingInt(TriggerDefinitionResponse::schemaVersion)
            .thenComparing(
                    TriggerDefinitionResponse::outcome,
                    Comparator.nullsFirst(Comparator.naturalOrder())
            );

    private final EventCatalog eventCatalog;
    private final ActionCatalog actionCatalog;
    private final NotificationContextEnricherCatalog contextEnricherCatalog;

    public NotificationTriggerDefinitionController(
            EventCatalog eventCatalog,
            ActionCatalog actionCatalog,
            NotificationContextEnricherCatalog contextEnricherCatalog
    ) {
        this.eventCatalog = eventCatalog;
        this.actionCatalog = actionCatalog;
        this.contextEnricherCatalog = contextEnricherCatalog;
    }

    @GetMapping
    @RequirePermission(
            permissionCode = READ_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<TriggerDefinitionResponse>> list(
            @RequestParam(required = false) MessageTriggerKind kind,
            @RequestParam(required = false) String sourceModule,
            @RequestParam(required = false) String keyword
    ) {
        return WebResponse.success(listDefinitions(kind, sourceModule, keyword));
    }

    private List<TriggerDefinitionResponse> listDefinitions(
            MessageTriggerKind kind,
            String sourceModule,
            String keyword
    ) {
        String normalizedModule = normalizeFilter(sourceModule);
        String normalizedKeyword = normalizeFilter(keyword);
        Stream<TriggerDefinitionResponse> definitions = Stream.concat(
                eventCatalog.notificationDefinitions().stream().map(this::toResponse),
                actionCatalog.notificationDefinitions().stream().map(this::toResponse)
        );
        return definitions
                .filter(definition -> kind == null || definition.kind() == kind)
                .filter(definition -> normalizedModule == null
                        || definition.sourceModule().equals(normalizedModule))
                .filter(definition -> matchesKeyword(definition, normalizedKeyword))
                .sorted(DEFINITION_ORDER)
                .toList();
    }

    private TriggerDefinitionResponse toResponse(EventDefinition definition) {
        List<TriggerVariableResponse> templateVariables = templateVariables(definition.fields().values().stream());
        List<TriggerVariableResponse> eventPayloadVariables =
                eventPayloadVariables(definition.fields().values().stream());
        List<ContextEnrichmentDefinitionResponse> contextEnrichers = contextEnrichers(definition.eventType());
        return new TriggerDefinitionResponse(
                MessageTriggerKind.EVENT,
                definition.eventType(),
                definition.displayName(),
                definition.description(),
                definition.sourceModule(),
                definition.schemaVersion(),
                null,
                fields(definition.fields().values().stream()),
                templateVariables,
                eventPayloadVariables,
                conditionFields(definition.fields().values().stream()),
                definition.aggregateType(),
                definition.recommendedStrategyTypes(),
                definition.sampleVariables(),
                contextEnrichers,
                resolvedTemplateVariables(eventPayloadVariables, contextEnrichers)
        );
    }

    private TriggerDefinitionResponse toResponse(ActionDefinition definition) {
        List<TriggerVariableResponse> templateVariables = templateVariables(definition.fields().values().stream());
        List<TriggerVariableResponse> eventPayloadVariables =
                eventPayloadVariables(definition.fields().values().stream());
        List<ContextEnrichmentDefinitionResponse> contextEnrichers = contextEnrichers(definition.actionCode());
        return new TriggerDefinitionResponse(
                MessageTriggerKind.ACTION,
                definition.actionCode(),
                definition.displayName(),
                definition.description(),
                definition.sourceModule(),
                definition.schemaVersion(),
                definition.outcome(),
                fields(definition.fields().values().stream()),
                templateVariables,
                eventPayloadVariables,
                conditionFields(definition.fields().values().stream()),
                null,
                definition.recommendedStrategyTypes(),
                definition.sampleVariables(),
                contextEnrichers,
                resolvedTemplateVariables(eventPayloadVariables, contextEnrichers)
        );
    }

    private List<TriggerFieldResponse> fields(Stream<EventFieldDefinition> fields) {
        return fields
                .filter(field -> !field.sensitive())
                .map(field -> new TriggerFieldResponse(
                        field.fieldName(),
                        field.fieldType(),
                        field.required(),
                        field.conditionAllowed(),
                        field.templateAllowed(),
                        field.description()
                ))
                .sorted(Comparator.comparing(TriggerFieldResponse::fieldName))
                .toList();
    }

    private List<TriggerVariableResponse> templateVariables(Stream<EventFieldDefinition> fields) {
        return fields
                .filter(field -> !field.sensitive())
                .filter(EventFieldDefinition::templateAllowed)
                .map(field -> new TriggerVariableResponse(
                        field.fieldName(),
                        field.fieldType(),
                        field.required(),
                        field.description()
                ))
                .sorted(Comparator.comparing(TriggerVariableResponse::fieldName))
                .toList();
    }

    private List<TriggerVariableResponse> eventPayloadVariables(Stream<EventFieldDefinition> fields) {
        return fields
                .filter(this::isConfigurableEventPayloadField)
                .map(field -> new TriggerVariableResponse(
                        field.fieldName(),
                        field.fieldType(),
                        field.required(),
                        field.description()
                ))
                .sorted(Comparator.comparing(TriggerVariableResponse::fieldName))
                .toList();
    }

    private boolean isConfigurableEventPayloadField(EventFieldDefinition field) {
        return !field.sensitive() && (field.templateAllowed() || field.conditionAllowed());
    }

    private List<TriggerFieldResponse> conditionFields(Stream<EventFieldDefinition> fields) {
        return fields
                .filter(field -> !field.sensitive())
                .filter(EventFieldDefinition::conditionAllowed)
                .map(field -> new TriggerFieldResponse(
                        field.fieldName(),
                        field.fieldType(),
                        field.required(),
                        field.conditionAllowed(),
                        field.templateAllowed(),
                        field.description()
                ))
                .sorted(Comparator.comparing(TriggerFieldResponse::fieldName))
                .toList();
    }

    private List<ContextEnrichmentDefinitionResponse> contextEnrichers(String triggerCode) {
        List<NotificationContextEnrichmentDefinition> definitions =
                contextEnricherCatalog.definitionsForTrigger(triggerCode);
        return (definitions == null ? List.<NotificationContextEnrichmentDefinition>of() : definitions).stream()
                .map(definition -> new ContextEnrichmentDefinitionResponse(
                        definition.enricherType(),
                        definition.displayName(),
                        definition.description(),
                        definition.sourceModule(),
                        definition.applicableTriggerCodes(),
                        definition.requiredFields(),
                        enrichmentVariables(definition.variables())
                ))
                .toList();
    }

    private List<TriggerVariableResponse> resolvedTemplateVariables(
            List<TriggerVariableResponse> baseVariables,
            List<ContextEnrichmentDefinitionResponse> contextEnrichers
    ) {
        Map<String, TriggerVariableResponse> variables = new LinkedHashMap<>();
        for (TriggerVariableResponse variable : baseVariables) {
            variables.put(variable.fieldName(), variable);
        }
        for (ContextEnrichmentDefinitionResponse contextEnricher : contextEnrichers) {
            for (TriggerVariableResponse variable : contextEnricher.variables()) {
                variables.putIfAbsent(variable.fieldName(), variable);
            }
        }
        return variables.values().stream()
                .sorted(Comparator.comparing(TriggerVariableResponse::fieldName))
                .toList();
    }

    private List<TriggerVariableResponse> enrichmentVariables(List<NotificationContextEnrichmentVariable> variables) {
        return variables.stream()
                .map(variable -> new TriggerVariableResponse(
                        variable.variableName(),
                        variable.fieldType(),
                        variable.required(),
                        variable.description()
                ))
                .sorted(Comparator.comparing(TriggerVariableResponse::fieldName))
                .toList();
    }

    private boolean matchesKeyword(TriggerDefinitionResponse definition, String keyword) {
        if (keyword == null) {
            return true;
        }
        String normalizedKeyword = keyword.toLowerCase(Locale.ROOT);
        return containsIgnoreCase(definition.code(), normalizedKeyword)
                || containsIgnoreCase(definition.displayName(), normalizedKeyword)
                || containsIgnoreCase(definition.description(), normalizedKeyword)
                || containsIgnoreCase(definition.sourceModule(), normalizedKeyword);
    }

    private boolean containsIgnoreCase(String value, String normalizedKeyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(normalizedKeyword);
    }

    private String normalizeFilter(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public record TriggerFieldResponse(
            String fieldName,
            EventFieldType fieldType,
            boolean required,
            boolean conditionAllowed,
            boolean templateAllowed,
            String description
    ) {
    }

    public record TriggerVariableResponse(
            String fieldName,
            EventFieldType fieldType,
            boolean required,
            String description
    ) {
    }

    public record ContextEnrichmentDefinitionResponse(
            String enricherType,
            String displayName,
            String description,
            String sourceModule,
            List<String> applicableTriggerCodes,
            List<String> requiredFields,
            List<TriggerVariableResponse> variables
    ) {
    }

    public record TriggerDefinitionResponse(
            MessageTriggerKind kind,
            String code,
            String displayName,
            String description,
            String sourceModule,
            int schemaVersion,
            ActionOutcome outcome,
            List<TriggerFieldResponse> fields,
            List<TriggerVariableResponse> templateVariables,
            List<TriggerVariableResponse> eventPayloadVariables,
            List<TriggerFieldResponse> conditionFields,
            String defaultBizType,
            List<String> recommendedStrategyTypes,
            Map<String, String> sampleVariables,
            List<ContextEnrichmentDefinitionResponse> availableContextEnrichers,
            List<TriggerVariableResponse> resolvedTemplateVariables
    ) {
    }
}
