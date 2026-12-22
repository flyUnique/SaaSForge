package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.error.ErrorType;
import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.action.ActionDefinition;
import io.saasforge.event.action.ActionOutcome;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.notification.application.context.NotificationContextEnrichmentBinding;
import io.saasforge.notification.application.context.NotificationContextEnrichmentVariable;
import io.saasforge.notification.application.context.NotificationContextEnricherCatalog;
import io.saasforge.notification.domain.MessageContentFormatPolicy;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyConfigValidator;
import io.saasforge.notification.application.recipient.FixedRecipientsStrategyResolver;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyCatalog;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyDefinition;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.SecurityContext;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class MessageRuleValidator {


    private final io.saasforge.notification.port.NotificationDeliveryTargetCatalog targets;
    private final EventCatalog eventCatalog;
    private final ActionCatalog actionCatalog;
    private final NotificationRepository repository;
    private final TemplateVariableSchemaParser parser;
    private final MessageRecipientStrategyCatalog recipientStrategyCatalog;
    private final RecipientStrategyConfigValidator recipientStrategyConfigValidator;
    private final NotificationContextEnricherCatalog contextEnricherCatalog;
    private final MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog;

    public MessageRuleValidator(
            EventCatalog eventCatalog,
            ActionCatalog actionCatalog,
            NotificationRepository repository,
            TemplateVariableSchemaParser parser
    ) {
        this(
                eventCatalog,
                actionCatalog,
                repository,
                parser,
                new MessageRecipientStrategyCatalog(List.of(new FixedRecipientsStrategyResolver())),
                new RecipientStrategyConfigValidator(),
                new NotificationContextEnricherCatalog(List.of()),
                new MessageTemplateRouteStrategyCatalog(List.of())
        );
    }

    public MessageRuleValidator(
            EventCatalog eventCatalog,
            ActionCatalog actionCatalog,
            NotificationRepository repository,
            TemplateVariableSchemaParser parser,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            RecipientStrategyConfigValidator recipientStrategyConfigValidator
    ) {
        this(
                eventCatalog,
                actionCatalog,
                repository,
                parser,
                recipientStrategyCatalog,
                recipientStrategyConfigValidator,
                new NotificationContextEnricherCatalog(List.of()),
                new MessageTemplateRouteStrategyCatalog(List.of())
        );
    }

    public MessageRuleValidator(
            EventCatalog eventCatalog,
            ActionCatalog actionCatalog,
            NotificationRepository repository,
            TemplateVariableSchemaParser parser,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            RecipientStrategyConfigValidator recipientStrategyConfigValidator,
            NotificationContextEnricherCatalog contextEnricherCatalog
    ) {
        this(
                eventCatalog,
                actionCatalog,
                repository,
                parser,
                recipientStrategyCatalog,
                recipientStrategyConfigValidator,
                contextEnricherCatalog,
                new MessageTemplateRouteStrategyCatalog(List.of())
        );
    }

    public MessageRuleValidator(
            EventCatalog eventCatalog,
            ActionCatalog actionCatalog,
            NotificationRepository repository,
            TemplateVariableSchemaParser parser,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            RecipientStrategyConfigValidator recipientStrategyConfigValidator,
            NotificationContextEnricherCatalog contextEnricherCatalog,
            MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog
    ) {
        this(eventCatalog, actionCatalog, repository, parser, recipientStrategyCatalog, recipientStrategyConfigValidator,
                contextEnricherCatalog, templateRouteStrategyCatalog, io.saasforge.notification.port.NotificationDeliveryTargetCatalog.unavailable());
    }

    public MessageRuleValidator(EventCatalog eventCatalog, ActionCatalog actionCatalog, NotificationRepository repository,
            TemplateVariableSchemaParser parser, MessageRecipientStrategyCatalog recipientStrategyCatalog,
            RecipientStrategyConfigValidator recipientStrategyConfigValidator, NotificationContextEnricherCatalog contextEnricherCatalog,
            MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog, io.saasforge.notification.port.NotificationDeliveryTargetCatalog targets) {
        this.targets = Objects.requireNonNull(targets);
        this.eventCatalog = Objects.requireNonNull(eventCatalog, "eventCatalog must not be null");
        this.actionCatalog = Objects.requireNonNull(actionCatalog, "actionCatalog must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.parser = Objects.requireNonNull(parser, "parser must not be null");
        this.recipientStrategyCatalog = Objects.requireNonNull(
                recipientStrategyCatalog,
                "recipientStrategyCatalog must not be null"
        );
        this.recipientStrategyConfigValidator = Objects.requireNonNull(
                recipientStrategyConfigValidator,
                "recipientStrategyConfigValidator must not be null"
        );
        this.contextEnricherCatalog = Objects.requireNonNull(
                contextEnricherCatalog,
                "contextEnricherCatalog must not be null"
        );
        this.templateRouteStrategyCatalog = Objects.requireNonNull(
                templateRouteStrategyCatalog,
                "templateRouteStrategyCatalog must not be null"
        );
    }

    public void requireTarget(SecurityContext context, String code) { targets.requireSelection(context, code); }
    public void requirePublishedTarget(SecurityContext context, String code) { targets.lockSelection(context, code); }

    public void validate(CreateMessageEventRuleCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireTarget(command.context(), command.mqBindingCode());
        validateOwned(
                command.context(), command.ownerScope(),
                command.triggerKey(),
                command.bizType(),
                command.bizId(),
                command.templateBindings(),
                command.recipientStrategies(),
                command.contextEnrichments()
        );
    }

    public void validate(UpdateMessageEventRuleCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        requireTarget(command.context(), command.mqBindingCode());
        validateOwned(
                command.context(), command.ownerScope(),
                command.triggerKey(),
                command.bizType(),
                command.bizId(),
                command.templateBindings(),
                command.recipientStrategies(),
                command.contextEnrichments()
        );
    }

    public void validate(
            SecurityContext context,
            MessageTriggerKey triggerKey,
            String bizType,
            String bizId,
            List<TemplateBinding> templateBindings,
            List<RecipientStrategyBinding> recipientStrategies
    ) {
        validate(context, triggerKey, bizType, bizId, templateBindings, recipientStrategies, List.of());
    }

    public void validate(
            SecurityContext context,
            MessageTriggerKey triggerKey,
            String bizType,
            String bizId,
            List<TemplateBinding> templateBindings,
            List<RecipientStrategyBinding> recipientStrategies,
            List<NotificationContextEnrichmentBinding> contextEnrichments
    ) {
        Objects.requireNonNull(context, "context must not be null");
        validateContract(triggerKey, bizType, bizId, templateBindings, recipientStrategies, contextEnrichments,
                (code, channel) -> MessageRuleTemplateLookup.Content.of(repository.findPublishedTemplate(context.appId(), context.tenantId(), code, channel)
                        .orElseThrow(() -> badRequest("NOTIFICATION_TEMPLATE_UNAVAILABLE", "published template not found"))));
    }

    public void validateOwned(SecurityContext context, MetadataScope ownerScope,
            MessageTriggerKey triggerKey, String bizType, String bizId, List<TemplateBinding> templateBindings,
            List<RecipientStrategyBinding> recipientStrategies, List<NotificationContextEnrichmentBinding> contextEnrichments) {
        Long ownerTenant = io.saasforge.notification.application.NotificationMetadataOwners.owner(ownerScope, context).tenantId();
        validateContract(triggerKey, bizType, bizId, templateBindings, recipientStrategies, contextEnrichments,
                (code, channel) -> MessageRuleTemplateLookup.Content.of((ownerTenant == null
                        ? repository.findExactPublishedTemplate(context.appId(), null, code, channel)
                        : repository.findPublishedTemplate(context.appId(), ownerTenant, code, channel))
                        .orElseThrow(() -> badRequest("NOTIFICATION_TEMPLATE_UNAVAILABLE", "published owner template not found"))));
    }

    public void validateContract(MessageTriggerKey triggerKey, String bizType, String bizId, List<TemplateBinding> templateBindings,
            List<RecipientStrategyBinding> recipientStrategies, List<NotificationContextEnrichmentBinding> contextEnrichments,
            MessageRuleTemplateLookup templates) {
        Objects.requireNonNull(triggerKey, "triggerKey must not be null");
        Objects.requireNonNull(templates, "templates must not be null");
        Map<String, EventFieldDefinition> fields = switch (triggerKey.kind()) {
            case EVENT -> eventCatalog.find(triggerKey.code(), triggerKey.schemaVersion())
                    .filter(EventDefinition::notificationTriggerable)
                    .map(EventDefinition::fields)
                    .orElseThrow(() -> badRequest(
                            "NOTIFICATION_TRIGGER_UNKNOWN",
                            "trigger definition not found"
                    ));
            case ACTION -> actionCatalog.find(
                            triggerKey.code(),
                            ActionOutcome.valueOf(triggerKey.outcome()),
                            triggerKey.schemaVersion()
                    )
                    .filter(ActionDefinition::notificationTriggerable)
                    .map(ActionDefinition::fields)
                    .orElseThrow(() -> badRequest(
                            "NOTIFICATION_TRIGGER_UNKNOWN",
                            "trigger definition not found"
                    ));
        };
        validateConditionField("bizType", bizType, fields);
        validateConditionField("bizId", bizId, fields);
        Map<String, NotificationContextEnrichmentVariable> enrichmentVariables =
                contextEnricherCatalog.validateAndVariables(triggerKey, fields, contextEnrichments);
        List<TemplateBinding> bindings = templateBindings == null ? List.of() : templateBindings;
        for (TemplateBinding binding : bindings) {
            validateTemplateBinding(templates, binding, fields, enrichmentVariables);
        }
        validateRecipientStrategiesForTrigger(recipientStrategies, fields);
    }

    private void validateTemplateBinding(
            MessageRuleTemplateLookup templates,
            TemplateBinding binding,
            Map<String, EventFieldDefinition> fields,
            Map<String, NotificationContextEnrichmentVariable> enrichmentVariables
    ) {
        validateTemplateRouteBinding(binding);
        MessageRuleTemplateLookup.Content firstTemplate = null;
        for (String code : binding.candidateTemplateCodes()) {
            var template = templates.require(code, binding.channel());
            if (!MessageContentFormatPolicy.supports(binding.channel(), template.contentFormat())) {
                throw badRequest(
                        "NOTIFICATION_CONTENT_FORMAT_UNSUPPORTED",
                        "content format " + template.contentFormat()
                                + " is unsupported by channels " + List.of(binding.channel())
                );
            }
            if (firstTemplate != null && template.messageType() != firstTemplate.messageType()) {
                throw badRequest(
                        "NOTIFICATION_TEMPLATE_ROUTE_MESSAGE_TYPE_MISMATCH",
                        "template route candidates must use the same message type"
                );
            }
            Map<String, TemplateVariableDefinition> variables = parser.parse(template.variablesSchema());
            validateTemplatePlaceholders(template, variables);
            validateTemplateVariables(variables, fields, enrichmentVariables);
            if (firstTemplate == null) {
                firstTemplate = template;
            }
        }
    }

    private void validateTemplateRouteBinding(TemplateBinding binding) {
        if (binding.routeStrategy() == null) {
            return;
        }
        MessageTemplateRouteStrategyDefinition definition =
                templateRouteStrategyCatalog.requireDefinition(binding.routeStrategy().strategyType());
        if (!definition.supportedChannels().contains(binding.channel())) {
            throw badRequest(
                    "NOTIFICATION_TEMPLATE_ROUTE_STRATEGY_CHANNEL_INVALID",
                    "template route strategy channel is unsupported: " + binding.routeStrategy().strategyType()
            );
        }
        templateRouteStrategyCatalog.validateBinding(binding);
        if (binding.templateRoutes().isEmpty()) {
            throw badRequest(
                    "NOTIFICATION_TEMPLATE_ROUTE_EMPTY",
                    "template route candidates must not be empty"
            );
        }
        Set<String> routeKeys = new LinkedHashSet<>();
        for (TemplateRouteBinding route : binding.templateRoutes()) {
            if (!routeKeys.add(route.routeKey())) {
                throw badRequest(
                        "NOTIFICATION_TEMPLATE_ROUTE_DUPLICATE_KEY",
                        "template route key is duplicated: " + route.routeKey()
                );
            }
        }
    }

    public void validateRecipientStrategiesForManual(
            List<RecipientStrategyBinding> bindings,
            String bizType,
            String bizId
    ) {
        for (RecipientStrategyBinding binding : bindings == null ? List.<RecipientStrategyBinding>of() : bindings) {
            MessageRecipientStrategyDefinition definition = recipientStrategyCatalog.requireDefinition(binding.strategyType());
            if (!definition.supportedChannels().containsAll(binding.channels())) {
                throw badRequest(
                        "NOTIFICATION_RECIPIENT_STRATEGY_CHANNEL_INVALID",
                        "recipient strategy channels are not supported: " + binding.strategyType()
                );
            }
            recipientStrategyConfigValidator.validate(definition.configSchema(), binding.configPayload());
            recipientStrategyCatalog.validateBinding(binding);
            if (definition.requiresBizReference() && (isBlank(bizType) || isBlank(bizId))) {
                throw badRequest(
                        "NOTIFICATION_RECIPIENT_STRATEGY_BIZ_REFERENCE_REQUIRED",
                        "recipient strategy requires non-blank bizType and bizId"
                );
            }
        }
    }

    private void validateRecipientStrategiesForTrigger(
            List<RecipientStrategyBinding> bindings,
            Map<String, EventFieldDefinition> fields
    ) {
        for (RecipientStrategyBinding binding : bindings == null ? List.<RecipientStrategyBinding>of() : bindings) {
            MessageRecipientStrategyDefinition definition = recipientStrategyCatalog.requireDefinition(binding.strategyType());
            if (!definition.supportedChannels().containsAll(binding.channels())) {
                throw badRequest(
                        "NOTIFICATION_RECIPIENT_STRATEGY_CHANNEL_INVALID",
                        "recipient strategy channels are not supported: " + binding.strategyType()
                );
            }
            recipientStrategyConfigValidator.validate(definition.configSchema(), binding.configPayload());
            recipientStrategyCatalog.validateBinding(binding);
            if (definition.requiresBizReference()) {
                validateTriggerBusinessReference(fields);
            }
        }
    }

    private static void validateTriggerBusinessReference(Map<String, EventFieldDefinition> fields) {
        validateRequiredBusinessReferenceField(fields, "bizType");
        validateRequiredBusinessReferenceField(fields, "bizId");
    }

    private static void validateRequiredBusinessReferenceField(
            Map<String, EventFieldDefinition> fields,
            String fieldName
    ) {
        EventFieldDefinition field = fields.get(fieldName);
        if (field == null
                || field.sensitive()
                || !field.required()
                || !field.conditionAllowed()
                || field.fieldType() != EventFieldType.STRING) {
            throw badRequest(
                    "NOTIFICATION_RECIPIENT_STRATEGY_BIZ_REFERENCE_REQUIRED",
                    "recipient strategy requires trigger field: " + fieldName
            );
        }
    }

    private static void validateTemplatePlaceholders(
            MessageRuleTemplateLookup.Content template,
            Map<String, TemplateVariableDefinition> variables
    ) {
        validateTemplatePlaceholders(template.subjectTemplate(), variables);
        validateTemplatePlaceholders(template.bodyTemplate(), variables);
    }

    private static void validateTemplatePlaceholders(String content, Map<String, TemplateVariableDefinition> variables) {
        MessageTemplatePlaceholderValidator.validate(content, variables);
    }

    private static void validateConditionField(
            String conditionName,
            String conditionValue,
            Map<String, EventFieldDefinition> fields
    ) {
        if (conditionValue == null || conditionValue.isBlank()) {
            return;
        }
        EventFieldDefinition field = fields.get(conditionName);
        if (field == null || !field.conditionAllowed()) {
            throw badRequest(
                    "NOTIFICATION_CONDITION_FIELD_INVALID",
                    "condition field is not available: " + conditionName
            );
        }
    }

    private static void validateTemplateVariables(
            Map<String, TemplateVariableDefinition> variables,
            Map<String, EventFieldDefinition> fields,
            Map<String, NotificationContextEnrichmentVariable> enrichmentVariables
    ) {
        for (TemplateVariableDefinition variable : variables.values()) {
            EventFieldDefinition field = fields.get(variable.variableName());
            if (field != null && isCompatible(variable, field)) {
                continue;
            }
            NotificationContextEnrichmentVariable enrichmentVariable =
                    enrichmentVariables.get(variable.variableName());
            if (enrichmentVariable != null && isCompatible(variable, enrichmentVariable)) {
                continue;
            }
            throw badRequest(
                    "NOTIFICATION_TEMPLATE_VARIABLE_INVALID",
                    "template variable is not compatible: " + variable.variableName()
            );
        }
    }

    private static boolean isCompatible(TemplateVariableDefinition variable, EventFieldDefinition field) {
        return !field.sensitive()
                && (field.templateAllowed() || field.conditionAllowed())
                && field.fieldType() == variable.fieldType()
                && (!variable.required() || field.required());
    }

    private static boolean isCompatible(
            TemplateVariableDefinition variable,
            NotificationContextEnrichmentVariable enrichmentVariable
    ) {
        return enrichmentVariable.fieldType() == variable.fieldType()
                && (!variable.required() || enrichmentVariable.required());
    }

    private static NotificationException badRequest(String errorCode, String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, errorCode, message);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
