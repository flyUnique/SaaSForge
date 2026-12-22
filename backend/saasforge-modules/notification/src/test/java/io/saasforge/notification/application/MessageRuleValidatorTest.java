package io.saasforge.notification.application;

import io.saasforge.error.ErrorType;
import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.action.ActionDefinition;
import io.saasforge.event.action.ActionDefinitionProvider;
import io.saasforge.event.action.ActionOutcome;
import io.saasforge.event.action.DefaultActionCatalog;
import io.saasforge.event.catalog.DefaultEventCatalog;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.notification.adapter.memory.InMemoryNotificationRepository;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyConfigValidator;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageRuleValidatorTest {

    private static final String TEMPLATE_CODE = "payment_notice";
    private static final Instant NOW = Instant.parse("2026-07-15T00:00:00Z");

    private final InMemoryNotificationRepository repository = new InMemoryNotificationRepository();

    @Test
    void parsesLegacyLowerCaseTypesWithLocaleRoot() {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            Map<String, TemplateVariableDefinition> definitions = new TemplateVariableSchemaParser().parse(
                    "{\"name\":{\"type\":\"string\",\"required\":true}}"
            );

            assertThat(definitions).containsExactly(Map.entry(
                    "name",
                    new TemplateVariableDefinition("name", EventFieldType.STRING, true)
            ));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "[]",
            "null",
            "{\"amount\":[]}",
            "{\"amount\":null}",
            "{\"amount\":\"DECIMAL\"}",
            "{\"amount\":{\"required\":true}}",
            "{\"amount\":{\"type\":\"MONEY\",\"required\":true}}",
            "{\"amount\":{\"type\":\"DECIMAL\"}}",
            "{\"amount\":{\"type\":\"DECIMAL\",\"required\":\"yes\"}}",
            "{\"\":{\"type\":\"STRING\",\"required\":true}}",
            "{\"   \":{\"type\":\"STRING\",\"required\":true}}",
            "{\"amount\":{\"type\":\"DECIMAL\",\"required\":true},"
                    + "\"amount\":{\"type\":\"DECIMAL\",\"required\":false}}"
    })
    void rejectsMalformedVariableSchemas(String schema) {
        assertThatThrownBy(() -> new TemplateVariableSchemaParser().parse(schema))
                .isInstanceOfSatisfying(NotificationException.class, exception -> {
                    assertThat(exception.errorType()).isEqualTo(ErrorType.BAD_REQUEST);
                    assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_SCHEMA_INVALID");
                });
    }

    @Test
    void ignoresUnknownVariableDefinitionFields() {
        Map<String, TemplateVariableDefinition> definitions = new TemplateVariableSchemaParser().parse(
                "{\"code\":{\"type\":\"string\",\"required\":true,\"description\":\"otp\"}}"
        );

        assertThat(definitions).containsExactly(Map.entry(
                "code",
                new TemplateVariableDefinition("code", EventFieldType.STRING, true)
        ));
    }

    @Test
    void rejectsNullVariableSchemaInput() {
        assertThatThrownBy(() -> new TemplateVariableSchemaParser().parse(null))
                .isInstanceOfSatisfying(NotificationException.class, exception -> {
                    assertThat(exception.errorType()).isEqualTo(ErrorType.BAD_REQUEST);
                    assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_SCHEMA_INVALID");
                });
    }

    @Test
    void rejectsUnknownTrigger() {
        MessageRuleValidator validator = validator(emptyEventCatalog(), emptyActionCatalog());
        publishedTemplate("{}");

        assertBadRequest(
                () -> validator.validate(command(MessageTriggerKey.event("made.up.event", 1), null, null)),
                "NOTIFICATION_TRIGGER_UNKNOWN",
                "trigger definition not found"
        );
    }

    @Test
    void rejectsEventThatIsNotNotificationTriggerable() {
        MessageRuleValidator validator = validator(eventCatalog(eventDefinition(
                "payment.succeeded",
                1,
                false,
                paymentFields()
        )), emptyActionCatalog());
        publishedTemplate("{}");

        assertBadRequest(
                () -> validator.validate(command(MessageTriggerKey.event("payment.succeeded", 1), null, null)),
                "NOTIFICATION_TRIGGER_UNKNOWN",
                "trigger definition not found"
        );
    }

    @Test
    void rejectsUnknownActionVersion() {
        MessageRuleValidator validator = validator(emptyEventCatalog(), actionCatalog(actionDefinition(
                "workflow.node.submit",
                1,
                true,
                workflowActionFields()
        )));
        publishedTemplate("{}");

        assertBadRequest(
                () -> validator.validate(command(
                        MessageTriggerKey.action("workflow.node.submit", ActionOutcome.SUCCEEDED, 2),
                        null,
                        null
                )),
                "NOTIFICATION_TRIGGER_UNKNOWN",
                "trigger definition not found"
        );
    }

    @Test
    void rejectsVariableMissingFromEventContract() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());
        publishedTemplate("{\"customerName\":{\"type\":\"STRING\",\"required\":true}}");

        assertBadRequest(
                () -> validator.validate(command(MessageTriggerKey.event("payment.succeeded", 1), null, null)),
                "NOTIFICATION_TEMPLATE_VARIABLE_INVALID",
                "customerName"
        );
    }

    @Test
    void rejectsVariableWithDifferentType() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());
        publishedTemplate("{\"amount\":{\"type\":\"STRING\",\"required\":true}}");

        assertBadRequest(
                () -> validator.validate(command(MessageTriggerKey.event("payment.succeeded", 1), null, null)),
                "NOTIFICATION_TEMPLATE_VARIABLE_INVALID",
                "amount"
        );
    }

    @Test
    void rejectsVariableThatIsNotTemplateAllowed() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());
        publishedTemplate("{\"internalNote\":{\"type\":\"STRING\",\"required\":false}}");

        assertBadRequest(
                () -> validator.validate(command(MessageTriggerKey.event("payment.succeeded", 1), null, null)),
                "NOTIFICATION_TEMPLATE_VARIABLE_INVALID",
                "internalNote"
        );
    }

    @Test
    void acceptsConditionAllowedEventPayloadVariableAsTemplateContext() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());
        publishedTemplate("{\"bizId\":{\"type\":\"STRING\",\"required\":true}}");

        assertThatCode(() -> validator.validate(command(
                MessageTriggerKey.event("payment.succeeded", 1),
                null,
                null
        ))).doesNotThrowAnyException();
    }

    @Test
    void rejectsSensitiveVariable() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());
        publishedTemplate("{\"bankAccount\":{\"type\":\"STRING\",\"required\":false}}");

        assertBadRequest(
                () -> validator.validate(command(MessageTriggerKey.event("payment.succeeded", 1), null, null)),
                "NOTIFICATION_TEMPLATE_VARIABLE_INVALID",
                "bankAccount"
        );
    }

    @Test
    void rejectsRequiredTemplateVariableBackedByOptionalField() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());
        publishedTemplate("{\"reference\":{\"type\":\"STRING\",\"required\":true}}");

        assertBadRequest(
                () -> validator.validate(command(MessageTriggerKey.event("payment.succeeded", 1), null, null)),
                "NOTIFICATION_TEMPLATE_VARIABLE_INVALID",
                "reference"
        );
    }

    @Test
    void rejectsTemplatePlaceholderMissingFromVariablesSchema() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());
        publishedTemplate("付款成功 {{paymentId}}", "{}", "付款已确认");

        assertBadRequest(
                () -> validator.validate(command(MessageTriggerKey.event("payment.succeeded", 1), null, null)),
                "NOTIFICATION_TEMPLATE_VARIABLE_INVALID",
                "paymentId"
        );
    }

    @Test
    void rejectsConfiguredBizTypeWhenConditionFieldIsMissingWithoutLeakingValue() {
        MessageRuleValidator validator = validator(eventCatalog(eventDefinition(
                "payment.succeeded",
                1,
                true,
                Map.of("amount", field("amount", EventFieldType.DECIMAL, true, false, true, false))
        )), emptyActionCatalog());
        publishedTemplate("{}");

        assertThatThrownBy(() -> validator.validate(command(
                MessageTriggerKey.event("payment.succeeded", 1),
                "confidential-biz-type",
                null
        )))
                .isInstanceOfSatisfying(NotificationException.class, exception -> {
                    assertThat(exception.errorType()).isEqualTo(ErrorType.BAD_REQUEST);
                    assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_CONDITION_FIELD_INVALID");
                    assertThat(exception).hasMessageContaining("bizType");
                    assertThat(exception).hasMessageNotContaining("confidential-biz-type");
                });
    }

    @Test
    void rejectsConfiguredBizIdWhenConditionFieldIsNotAllowed() {
        Map<String, EventFieldDefinition> fields = new LinkedHashMap<>();
        fields.put("bizId", field("bizId", EventFieldType.STRING, true, false, false, false));
        MessageRuleValidator validator = validator(eventCatalog(eventDefinition(
                "payment.succeeded",
                1,
                true,
                fields
        )), emptyActionCatalog());
        publishedTemplate("{}");

        assertBadRequest(
                () -> validator.validate(command(
                        MessageTriggerKey.event("payment.succeeded", 1),
                        null,
                        "payment-100"
                )),
                "NOTIFICATION_CONDITION_FIELD_INVALID",
                "bizId"
        );
    }

    @Test
    void ignoresUnsetConditionValues() {
        MessageRuleValidator validator = validator(eventCatalog(eventDefinition(
                "payment.succeeded",
                1,
                true,
                Map.of("amount", field("amount", EventFieldType.DECIMAL, true, false, true, false))
        )), emptyActionCatalog());
        publishedTemplate("{\"amount\":{\"type\":\"DECIMAL\",\"required\":true}}");

        assertThatCode(() -> validator.validate(command(
                MessageTriggerKey.event("payment.succeeded", 1),
                null,
                " "
        ))).doesNotThrowAnyException();
    }

    @Test
    void usesTrustedCommandAppAndOwnerTenantToFindPublishedTemplate() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());
        publishedTemplate(2L, "{}");
        publishedTemplate(2L, 1L, "Foreign App", "{}", "Foreign App body");

        assertBadRequest(
                () -> validator.validate(command(MessageTriggerKey.event("payment.succeeded", 1), null, null)),
                "NOTIFICATION_TEMPLATE_UNAVAILABLE",
                "published owner template not found"
        );
    }

    @Test
    void acceptsCompatibleEventTemplate() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());
        publishedTemplate("{\"amount\":{\"type\":\"DECIMAL\",\"required\":true},"
                + "\"currency\":{\"type\":\"STRING\",\"required\":true}}");

        assertThatCode(() -> validator.validate(command(
                MessageTriggerKey.event("payment.succeeded", 1),
                "payment",
                "payment-100"
        ))).doesNotThrowAnyException();
    }

    @Test
    void acceptsCompatibleActionTemplate() {
        MessageRuleValidator validator = validator(emptyEventCatalog(), actionCatalog(actionDefinition(
                "workflow.node.submit",
                1,
                true,
                workflowActionFields()
        )));
        publishedTemplate("{\"nodeKey\":{\"type\":\"STRING\",\"required\":true}}");

        assertThatCode(() -> validator.validate(command(
                MessageTriggerKey.action("workflow.node.submit", ActionOutcome.SUCCEEDED, 1),
                "workflow_node",
                "workflow-100"
        ))).doesNotThrowAnyException();
    }

    @Test
    void rejectsRecipientStrategyChannelOutsideDefinition() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());

        assertBadRequest(
                () -> validator.validateRecipientStrategiesForManual(
                        List.of(new RecipientStrategyBinding(
                                "EMAIL_ONLY", List.of(MessageChannel.SMS), true, Map.of("enabled", true)
                        )),
                        null,
                        null
                ),
                "NOTIFICATION_RECIPIENT_STRATEGY_CHANNEL_INVALID",
                "not supported"
        );
    }

    @Test
    void rejectsRecipientStrategyThatRequiresBusinessReferenceWithoutBothFields() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());

        assertBadRequest(
                () -> validator.validateRecipientStrategiesForManual(
                        List.of(new RecipientStrategyBinding(
                                "BIZ_RECIPIENT", List.of(MessageChannel.EMAIL), true, Map.of("enabled", true)
                        )),
                        "application",
                        " "
                ),
                "NOTIFICATION_RECIPIENT_STRATEGY_BIZ_REFERENCE_REQUIRED",
                "bizType and bizId"
        );
    }

    @Test
    void acceptsBizRecipientStrategyForWildcardRuleWhenTriggerDefinesBusinessReferenceFields() {
        MessageRuleValidator validator = validator(paymentCatalog(), emptyActionCatalog());
        publishedTemplate("{}");

        assertThatCode(() -> validator.validate(command(
                MessageTriggerKey.event("payment.succeeded", 1),
                null,
                null,
                List.of(new RecipientStrategyBinding(
                        "BIZ_RECIPIENT", List.of(MessageChannel.EMAIL), true, Map.of("enabled", true)
                ))
        ))).doesNotThrowAnyException();
    }

    @Test
    void rejectsBizRecipientStrategyWhenTriggerDoesNotProvideRequiredBusinessReferenceFields() {
        MessageRuleValidator validator = validator(eventCatalog(eventDefinition(
                "payment.succeeded",
                1,
                true,
                Map.of("amount", field("amount", EventFieldType.DECIMAL, true, false, true, false))
        )), emptyActionCatalog());
        publishedTemplate("{}");

        assertBadRequest(
                () -> validator.validate(command(
                        MessageTriggerKey.event("payment.succeeded", 1),
                        null,
                        null,
                        List.of(new RecipientStrategyBinding(
                                "BIZ_RECIPIENT", List.of(MessageChannel.EMAIL), true, Map.of("enabled", true)
                        ))
                )),
                "NOTIFICATION_RECIPIENT_STRATEGY_BIZ_REFERENCE_REQUIRED",
                "bizType"
        );
    }

    private MessageRuleValidator validator(EventCatalog eventCatalog, ActionCatalog actionCatalog) {
        return new MessageRuleValidator(
                eventCatalog,
                actionCatalog,
                repository,
                new TemplateVariableSchemaParser(),
                new MessageRecipientStrategyCatalog(List.of(emailOnlyResolver(), bizRecipientResolver())),
                new RecipientStrategyConfigValidator()
        );
    }

    private static MessageRecipientStrategyResolverPort emailOnlyResolver() {
        return strategyResolver("EMAIL_ONLY", List.of(MessageChannel.EMAIL), false);
    }

    private static MessageRecipientStrategyResolverPort bizRecipientResolver() {
        return strategyResolver("BIZ_RECIPIENT", List.of(MessageChannel.EMAIL), true);
    }

    private static MessageRecipientStrategyResolverPort strategyResolver(
            String strategyType,
            List<MessageChannel> supportedChannels,
            boolean requiresBizReference
    ) {
        return new MessageRecipientStrategyResolverPort() {
            @Override
            public io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition definition() {
                return new io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition(
                        strategyType,
                        strategyType,
                        "test strategy",
                        "test",
                        supportedChannels,
                        supportedChannels,
                        Map.of(
                                "type", "object",
                                "properties", Map.of("enabled", Map.of("type", "boolean")),
                                "additionalProperties", false
                        ),
                        requiresBizReference
                );
            }

            @Override
            public io.saasforge.notification.application.recipient.RecipientStrategyResolution resolve(
                    io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand command
            ) {
                throw new UnsupportedOperationException("not needed for validation");
            }
        };
    }

    private CreateMessageEventRuleCommand command(MessageTriggerKey triggerKey, String bizType, String bizId) {
        return command(triggerKey, bizType, bizId, List.of());
    }

    private CreateMessageEventRuleCommand command(
            MessageTriggerKey triggerKey,
            String bizType,
            String bizId,
            List<RecipientStrategyBinding> recipientStrategies
    ) {
        return new CreateMessageEventRuleCommand(
                adminContext(1L), io.saasforge.metadata.MetadataScope.TENANT,
                "payment-notice",
                "付款成功通知",
                triggerKey,
                bizType,
                bizId,
                List.of(new TemplateBinding(MessageChannel.INBOX, TEMPLATE_CODE, true)),
                recipientStrategies,
                0
        );
    }

    private MessageTemplate publishedTemplate(String variablesSchema) {
        return publishedTemplate(1L, variablesSchema);
    }

    private MessageTemplate publishedTemplate(Long tenantId, String variablesSchema) {
        return publishedTemplate(tenantId, "付款成功", variablesSchema, "付款已确认");
    }

    private MessageTemplate publishedTemplate(String subjectTemplate, String variablesSchema, String bodyTemplate) {
        return publishedTemplate(1L, subjectTemplate, variablesSchema, bodyTemplate);
    }

    private MessageTemplate publishedTemplate(
            Long tenantId,
            String subjectTemplate,
            String variablesSchema,
            String bodyTemplate
    ) {
        return publishedTemplate(1L, tenantId, subjectTemplate, variablesSchema, bodyTemplate);
    }

    private MessageTemplate publishedTemplate(
            Long appId,
            Long tenantId,
            String subjectTemplate,
            String variablesSchema,
            String bodyTemplate
    ) {
        MessageTemplate template = MessageTemplate.draft(
                100L + tenantId + (appId - 1L) * 1000L,
                appId,
                tenantId,
                TEMPLATE_CODE,
                "付款成功通知",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                subjectTemplate,
                bodyTemplate,
                null,
                variablesSchema,
                "{}",
                1001L,
                NOW
        ).publish(
                1001L,
                NOW
        );
        repository.saveTemplate(template);
        return template;
    }

    private static EventCatalog paymentCatalog() {
        return eventCatalog(eventDefinition("payment.succeeded", 1, true, paymentFields()));
    }

    private static EventCatalog emptyEventCatalog() {
        return eventCatalog();
    }

    private static EventCatalog eventCatalog(EventDefinition... definitions) {
        if (definitions.length == 0) {
            return new DefaultEventCatalog(List.of());
        }
        EventDefinitionProvider provider = new EventDefinitionProvider() {
            @Override
            public String sourceModule() {
                return "payment";
            }

            @Override
            public String providerId() {
                return "test-payment-events";
            }

            @Override
            public Collection<EventDefinition> definitions() {
                return List.of(definitions);
            }
        };
        return new DefaultEventCatalog(List.of(provider));
    }

    private static ActionCatalog emptyActionCatalog() {
        return actionCatalog();
    }

    private static ActionCatalog actionCatalog(ActionDefinition... definitions) {
        if (definitions.length == 0) {
            return new DefaultActionCatalog(List.of());
        }
        ActionDefinitionProvider provider = new ActionDefinitionProvider() {
            @Override
            public String sourceModule() {
                return "workflow";
            }

            @Override
            public String providerId() {
                return "test-workflow-actions";
            }

            @Override
            public Collection<ActionDefinition> definitions() {
                return List.of(definitions);
            }
        };
        return new DefaultActionCatalog(List.of(provider));
    }

    private static EventDefinition eventDefinition(
            String code,
            int schemaVersion,
            boolean notificationTriggerable,
            Map<String, EventFieldDefinition> fields
    ) {
        return new EventDefinition(
                code,
                "付款成功",
                "付款成功事件",
                "payment",
                "payment",
                schemaVersion,
                notificationTriggerable,
                fields
        );
    }

    private static ActionDefinition actionDefinition(
            String code,
            int schemaVersion,
            boolean notificationTriggerable,
            Map<String, EventFieldDefinition> fields
    ) {
        return new ActionDefinition(
                code,
                "提交流程节点",
                "流程节点提交成功",
                "workflow",
                ActionOutcome.SUCCEEDED,
                schemaVersion,
                notificationTriggerable,
                fields
        );
    }

    private static Map<String, EventFieldDefinition> paymentFields() {
        Map<String, EventFieldDefinition> fields = new LinkedHashMap<>();
        fields.put("amount", field("amount", EventFieldType.DECIMAL, true, false, true, false));
        fields.put("currency", field("currency", EventFieldType.STRING, true, false, true, false));
        fields.put("reference", field("reference", EventFieldType.STRING, false, false, true, false));
        fields.put("bizType", field("bizType", EventFieldType.STRING, true, true, false, false));
        fields.put("bizId", field("bizId", EventFieldType.STRING, true, true, false, false));
        fields.put("internalNote", field("internalNote", EventFieldType.STRING, false, false, false, false));
        fields.put("bankAccount", field("bankAccount", EventFieldType.STRING, false, false, false, true));
        return fields;
    }

    private static Map<String, EventFieldDefinition> workflowActionFields() {
        Map<String, EventFieldDefinition> fields = new LinkedHashMap<>();
        fields.put("nodeKey", field("nodeKey", EventFieldType.STRING, true, false, true, false));
        fields.put("bizType", field("bizType", EventFieldType.STRING, true, true, false, false));
        fields.put("bizId", field("bizId", EventFieldType.STRING, true, true, false, false));
        return fields;
    }

    private static EventFieldDefinition field(
            String name,
            EventFieldType type,
            boolean required,
            boolean conditionAllowed,
            boolean templateAllowed,
            boolean sensitive
    ) {
        return new EventFieldDefinition(
                name,
                type,
                required,
                conditionAllowed,
                templateAllowed,
                sensitive,
                name + " field"
        );
    }

    private static SecurityContext adminContext(Long tenantId) {
        return new SecurityContext(
                new TenantContext(tenantId, "platform-default", "PLATFORM", "Default Platform Tenant", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "trace-test"
        );
    }

    private static void assertBadRequest(
            org.assertj.core.api.ThrowableAssert.ThrowingCallable callable,
            String errorCode,
            String message
    ) {
        assertThatThrownBy(callable)
                .isInstanceOfSatisfying(NotificationException.class, exception -> {
                    assertThat(exception.errorType()).isEqualTo(ErrorType.BAD_REQUEST);
                    assertThat(exception.errorCode()).isEqualTo(errorCode);
                    assertThat(exception).hasMessageContaining(message);
                });
    }
}
