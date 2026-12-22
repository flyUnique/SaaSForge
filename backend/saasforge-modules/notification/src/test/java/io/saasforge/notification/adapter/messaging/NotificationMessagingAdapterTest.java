package io.saasforge.notification.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.event.action.ActionOutcome;
import io.saasforge.event.action.ActionDefinition;
import io.saasforge.event.action.ActionDefinitionProvider;
import io.saasforge.event.action.ActionTriggerEnvelope;
import io.saasforge.event.action.ActionTriggerListener;
import io.saasforge.event.action.DefaultActionCatalog;
import io.saasforge.event.catalog.DefaultEventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.notification.adapter.memory.InMemoryNotificationRepository;
import io.saasforge.notification.application.CreateMessageEventRuleCommand;
import io.saasforge.notification.application.CreateMessageTemplateCommand;
import io.saasforge.notification.application.CreateNotificationFromTriggerCommand;
import io.saasforge.notification.application.DispatchMessageDeliveryCommand;
import io.saasforge.notification.application.MessageRequestResult;
import io.saasforge.notification.application.MessageRuleValidator;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.application.NotificationRuleCatalog;
import io.saasforge.notification.application.NotificationTriggerResult;
import io.saasforge.notification.application.PublishMessageTemplateCommand;
import io.saasforge.notification.application.SendManualNotificationCommand;
import io.saasforge.notification.application.SimpleMessageTemplateRenderer;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.TemplateVariableSchemaParser;
import io.saasforge.notification.application.recipient.FixedRecipientsStrategyResolver;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.RecipientChannelPlanner;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBindingJsonCodec;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.MessageDeliveryDispatchPort;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.payment.domain.PaymentEventDefinitionProvider;
import io.saasforge.payment.domain.PaymentSucceeded;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationMessagingAdapterTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-09T01:00:00Z"), ZoneOffset.UTC);
    private static final String EMAIL_HASH =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void inMemoryRepositoryPrefersTenantTemplateOverSharedTemplate() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageTemplate sharedTemplate = publishedSmsTemplate(91011L, null, "共享验证码 {{code}}", 2);
        MessageTemplate tenantTemplate = publishedSmsTemplate(
                91012L,
                2093184399095910402L,
                "租户验证码 {{code}}",
                1
        );
        repository.saveTemplate(sharedTemplate);
        repository.saveTemplate(tenantTemplate);

        assertThat(repository.findPublishedTemplate(
                1L,
                2093184399095910402L,
                "verification_sms_code",
                MessageChannel.SMS
        )).get().satisfies(template -> {
            assertThat(template.id()).isEqualTo(tenantTemplate.id());
            assertThat(template.bodyTemplate()).contains("租户验证码");
        });
    }

    @Test
    void inMemoryRepositoryTenantDisabledRuleShadowsSharedEnabledRule() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageTriggerKey triggerKey = MessageTriggerKey.event("verification.sms-code-requested", 1);
        repository.saveEventRule(eventRule(91021L, null, MessageEventRuleStatus.ENABLED, 100, triggerKey));
        repository.saveEventRule(eventRule(
                91022L,
                2093184399095910402L,
                MessageEventRuleStatus.DISABLED,
                200,
                triggerKey
        ));

        assertThat(repository.findEnabledEventRules(1L, 2093184399095910402L, triggerKey)).isEmpty();
    }

    @Test
    void inMemoryRepositoryDoesNotReadSharedTemplateFromAnotherApp() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageTemplate saasforgeTemplate = publishedSmsTemplate(91031L, 1L, null, "Platform Console {{code}}", 1);
        MessageTemplate secondaryAppTemplate = publishedSmsTemplate(91032L, 2L, null, "Secondary App {{code}}", 1);
        repository.saveTemplate(saasforgeTemplate);
        repository.saveTemplate(secondaryAppTemplate);

        assertThat(repository.findPublishedTemplate(
                2L,
                2093184399095910402L,
                "verification_sms_code",
                MessageChannel.SMS
        )).get().extracting(MessageTemplate::id).isEqualTo(secondaryAppTemplate.id());
    }

    @Test
    void inMemoryRepositoryDoesNotReadSharedRuleFromAnotherApp() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageTriggerKey triggerKey = MessageTriggerKey.event("verification.sms-code-requested", 1);
        MessageEventRule saasforgeRule = eventRule(
                91041L,
                1L,
                null,
                MessageEventRuleStatus.ENABLED,
                100,
                triggerKey
        );
        MessageEventRule secondaryAppRule = eventRule(
                91042L,
                2L,
                null,
                MessageEventRuleStatus.ENABLED,
                100,
                triggerKey
        );
        repository.saveEventRule(saasforgeRule);
        repository.saveEventRule(secondaryAppRule);

        assertThat(repository.findEnabledEventRules(2L, 2093184399095910402L, triggerKey))
                .extracting(MessageEventRule::id)
                .containsExactly(secondaryAppRule.id());
    }

    @Test
    void inMemoryRepositoryDoesNotExposeSharedTemplateWithoutCurrentTenant() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        repository.saveTemplate(publishedSmsTemplate(91051L, null, "共享验证码 {{code}}", 1));

        assertThat(repository.findPublishedTemplate(
                1L,
                null,
                "verification_sms_code",
                MessageChannel.SMS
        )).isEmpty();
    }

    @Test
    void inMemoryRepositoryDoesNotExposeSharedRuleWithoutCurrentTenant() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageTriggerKey triggerKey = MessageTriggerKey.event("verification.sms-code-requested", 1);
        repository.saveEventRule(eventRule(91052L, null, MessageEventRuleStatus.ENABLED, 100, triggerKey));

        assertThat(repository.findEnabledEventRules(1L, null, triggerKey)).isEmpty();
    }

    @Test
    void managementReadsSelectExactOwnerWhileTenantRuntimeInheritsOnlyItsAppSharedPublication() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageTemplate sharedTemplate = publishedSmsTemplate(91061L, null, "共享验证码 {{code}}", 1);
        MessageEventRule sharedRule = eventRule(91062L, null, MessageEventRuleStatus.ENABLED, 100,
                MessageTriggerKey.event("verification.sms-code-requested", 1));
        repository.saveTemplate(sharedTemplate);
        repository.saveEventRule(sharedRule);
        Long runtimeTenant = 2093184399095910402L;

        assertThat(repository.findTemplateById(1L, runtimeTenant, sharedTemplate.id())).isEmpty();
        assertThat(repository.findTemplates(1L, runtimeTenant, null, null, null, 1, 20)).isEmpty();
        assertThat(repository.countTemplates(1L, runtimeTenant, null, null, null)).isZero();
        assertThat(repository.findTemplatesByCode(1L, runtimeTenant, sharedTemplate.templateCode())).isEmpty();
        assertThat(repository.findLivePublishedVersion(1L, runtimeTenant, sharedTemplate.templateCode())).isEmpty();
        assertThat(repository.findLatestVersion(1L, runtimeTenant, sharedTemplate.templateCode())).isEmpty();
        assertThat(repository.countTemplateVersions(1L, runtimeTenant, sharedTemplate.templateCode())).isZero();
        assertThat(repository.findEventRuleById(1L, runtimeTenant, sharedRule.id())).isEmpty();
        assertThat(repository.findEventRules(1L, runtimeTenant, null, null, 1, 20)).isEmpty();
        assertThat(repository.countEventRules(1L, runtimeTenant, null, null)).isZero();

        assertThat(repository.findTemplates(1L, null, null, null, null, 1, 20)).containsExactly(sharedTemplate);
        assertThat(repository.countTemplates(1L, null, null, null, null)).isEqualTo(1L);
        assertThat(repository.findTemplatesByCode(1L, null, sharedTemplate.templateCode())).containsExactly(sharedTemplate);
        assertThat(repository.findLivePublishedVersion(1L, null, sharedTemplate.templateCode())).contains(1);
        assertThat(repository.findLatestVersion(1L, null, sharedTemplate.templateCode())).contains(1);
        assertThat(repository.countTemplateVersions(1L, null, sharedTemplate.templateCode())).isEqualTo(1);
        assertThat(repository.findEventRules(1L, null, null, null, 1, 20)).containsExactly(sharedRule);
        assertThat(repository.countEventRules(1L, null, null, null)).isEqualTo(1L);
        assertThat(repository.findPublishedTemplate(1L, runtimeTenant, sharedTemplate.templateCode(), MessageChannel.SMS)).contains(sharedTemplate);
        assertThat(repository.findEnabledEventRules(1L, runtimeTenant, sharedRule.triggerKey())).containsExactly(sharedRule);
        assertThat(repository.findTemplates(2L, null, null, null, null, 1, 20)).isEmpty();
        assertThat(repository.findEventRules(2L, null, null, null, 1, 20)).isEmpty();
        assertThat(repository.findPublishedTemplate(2L, runtimeTenant, sharedTemplate.templateCode(), MessageChannel.SMS)).isEmpty();
        assertThat(repository.findEnabledEventRules(2L, runtimeTenant, sharedRule.triggerKey())).isEmpty();
    }

    @Test
    void mapsActionSuccessToActionTrigger() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        when(service.createFromTrigger(any())).thenReturn(NotificationTriggerResult.noMatch());
        NotificationActionTriggerListener listener = actionListener(service);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("nodeName", "KYC secret body");
        payload.put("attempt", 2L);
        payload.put("tenantId", 999L);
        payload.put("principalId", 888L);
        payload.put("customerId", "customer-spoof");
        payload.put("email", "opaque-email-reference");
        ActionTriggerEnvelope envelope = new ActionTriggerEnvelope(
                "action-trigger-100",
                "workflow.node.submit",
                ActionOutcome.SUCCEEDED,
                2,
                "workflow_node",
                "workflow-1",
                CLOCK.instant(),
                payload,
                trustedContext(
                        "1",
                        "trace-action",
                        Map.of(
                                "principalType", "SYS_USER",
                                "principalId", "1001",
                                "principalName", "Trusted action actor"
                        )
                )
        );

        List<String> logs = captureFineLogs(
                NotificationActionTriggerListener.class,
                () -> listener.onAction(envelope)
        );

        ArgumentCaptor<CreateNotificationFromTriggerCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateNotificationFromTriggerCommand.class);
        verify(service).createFromTrigger(commandCaptor.capture());
        CreateNotificationFromTriggerCommand command = commandCaptor.getValue();
        assertThat(listener.listenerName()).isEqualTo(NotificationActionTriggerListener.LISTENER_NAME);
        assertThat(listener.actionCode()).isEqualTo(ActionTriggerListener.WILDCARD_ACTION_CODE);
        assertThat(command.triggerId()).isEqualTo("action-trigger-100");
        assertThat(command.triggerKey()).isEqualTo(
                MessageTriggerKey.action("workflow.node.submit", ActionOutcome.SUCCEEDED, 2)
        );
        assertThat(command.bizType()).isEqualTo("workflow_node");
        assertThat(command.bizId()).isEqualTo("workflow-1");
        assertThat(command.variables()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "nodeName", "KYC secret body",
                "attempt", "2",
                "tenantId", "999",
                "principalId", "888",
                "customerId", "customer-spoof",
                "email", "opaque-email-reference"
        ));
        assertThat(command.context().tenantId()).isEqualTo(1L);
        assertThat(command.context().actor().actorType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(command.context().actor().actorId()).isNull();
        assertThat(command.context().actor().displayName()).isEqualTo("System");
        assertThat(command.context().authMethod()).isEqualTo(AuthenticationMethod.SYSTEM_EXECUTION);
        assertThat(command.context().executionReference()).isEqualTo("action:action-trigger-100");
        assertThat(command.context().traceId()).isEqualTo("trace-action");
        assertThat(logs).containsExactly(
                "notification trigger routed: triggerId=action-trigger-100, triggerKind=ACTION, "
                        + "triggerCode=workflow.node.submit, schemaVersion=2, result=NO_MATCH"
        );
    }

    @Test
    void mapsDomainEventToEventTrigger() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        when(service.createFromTrigger(any())).thenReturn(NotificationTriggerResult.noMatch());
        NotificationEventListener listener = eventListener(service);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("amount", "1000.00 secret body");
        payload.put("retryable", true);
        payload.put("tenantId", 999L);
        payload.put("principalType", "CUSTOMER");
        payload.put("supplierId", "supplier-spoof");
        payload.put("phone", "opaque-phone-reference");
        payload.put("bizType", "customer_invoice");
        payload.put("bizId", "invoice-1");
        EventEnvelope envelope = new EventEnvelope(
                "evt-payment-100",
                "payment.succeeded",
                1,
                "payment",
                "payment-1",
                CLOCK.instant(),
                payload,
                trustedContext(
                        "2",
                        "trace-event",
                        Map.of(
                                "principalType", "SYSTEM",
                                "principalId", "2001",
                                "principalName", "Trusted event actor"
                        )
                )
        );

        List<String> logs = captureFineLogs(NotificationEventListener.class, () -> listener.onEvent(envelope));

        ArgumentCaptor<CreateNotificationFromTriggerCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateNotificationFromTriggerCommand.class);
        verify(service).createFromTrigger(commandCaptor.capture());
        CreateNotificationFromTriggerCommand command = commandCaptor.getValue();
        assertThat(listener.eventType()).isEqualTo(DomainEventListener.WILDCARD_EVENT_TYPE);
        assertThat(listener.dispatchMode()).isEqualTo(EventDispatchMode.SYNC_AFTER_COMMIT);
        assertThat(command.triggerId()).isEqualTo("evt-payment-100");
        assertThat(command.triggerKey()).isEqualTo(MessageTriggerKey.event("payment.succeeded", 1));
        assertThat(command.bizType()).isEqualTo("customer_invoice");
        assertThat(command.bizId()).isEqualTo("invoice-1");
        assertThat(command.variables()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "amount", "1000.00 secret body",
                "retryable", "true",
                "tenantId", "999",
                "principalType", "CUSTOMER",
                "supplierId", "supplier-spoof",
                "phone", "opaque-phone-reference",
                "bizType", "customer_invoice",
                "bizId", "invoice-1"
        ));
        assertThat(command.context().tenantId()).isEqualTo(2L);
        assertThat(command.context().actor().actorType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(command.context().actor().actorId()).isNull();
        assertThat(command.context().actor().displayName()).isEqualTo("System");
        assertThat(command.context().authMethod()).isEqualTo(AuthenticationMethod.SYSTEM_EXECUTION);
        assertThat(command.context().executionReference()).isEqualTo("event:evt-payment-100");
        assertThat(command.context().traceId()).isEqualTo("trace-event");
        assertThat(logs).containsExactly(
                "notification trigger routed: triggerId=evt-payment-100, triggerKind=EVENT, "
                        + "triggerCode=payment.succeeded, schemaVersion=1, result=NO_MATCH"
        );
    }

    @Test
    void mapsPaymentEventBusinessReferenceFromCatalogConditionPayloadFields() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        when(service.createFromTrigger(any())).thenReturn(NotificationTriggerResult.noMatch());
        NotificationEventListener listener = eventListener(service);
        PaymentSucceeded paymentSucceeded = new PaymentSucceeded(
                9001L,
                "PAY-9001",
                "customer_invoice",
                "invoice-7001",
                new BigDecimal("100.00"),
                "HKD"
        );

        listener.onEvent(new EventEnvelope(
                "evt-payment-business-reference",
                paymentSucceeded.eventType(),
                1,
                paymentSucceeded.aggregateType(),
                paymentSucceeded.aggregateId(),
                CLOCK.instant(),
                paymentSucceeded.payload(),
                trustedContext("2", null)
        ));

        ArgumentCaptor<CreateNotificationFromTriggerCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateNotificationFromTriggerCommand.class);
        verify(service).createFromTrigger(commandCaptor.capture());
        assertThat(commandCaptor.getValue()).satisfies(command -> {
            assertThat(command.bizType()).isEqualTo("customer_invoice");
            assertThat(command.bizId()).isEqualTo("invoice-7001");
        });
    }

    @Test
    void eventWithoutBusinessConditionFieldsRoutesWithAggregateBusinessReference() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        when(service.createFromTrigger(any())).thenReturn(NotificationTriggerResult.noMatch());
        NotificationEventListener listener = eventListener(service);

        listener.onEvent(new EventEnvelope(
                "evt-broadcast",
                "notification.broadcast",
                1,
                "notification",
                "broadcast-1",
                CLOCK.instant(),
                Map.of("safeValue", "system maintenance"),
                trustedContext("2", null)
        ));

        ArgumentCaptor<CreateNotificationFromTriggerCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateNotificationFromTriggerCommand.class);
        verify(service).createFromTrigger(commandCaptor.capture());
        assertThat(commandCaptor.getValue()).satisfies(command -> {
            assertThat(command.bizType()).isEqualTo("notification");
            assertThat(command.bizId()).isEqualTo("broadcast-1");
        });
    }

    @Test
    void eventListenerRejectsMissingCatalogBusinessReferenceWithoutCallingApplicationService() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        NotificationEventListener listener = eventListener(service);
        PaymentSucceeded paymentSucceeded = new PaymentSucceeded(
                9002L,
                "PAY-9002",
                "customer_invoice",
                "invoice-7002",
                new BigDecimal("100.00"),
                "HKD"
        );
        Map<String, Object> payloadWithoutBizId = new LinkedHashMap<>(paymentSucceeded.payload());
        payloadWithoutBizId.remove("bizId");

        assertThatThrownBy(() -> listener.onEvent(new EventEnvelope(
                "evt-payment-missing-biz-id",
                paymentSucceeded.eventType(),
                1,
                paymentSucceeded.aggregateType(),
                paymentSucceeded.aggregateId(),
                CLOCK.instant(),
                payloadWithoutBizId,
                trustedContext("2", null)
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bizId");

        verifyNoInteractions(service);
    }

    @Test
    void eventListenerRejectsMissingOrNonPositiveTenantWithoutCallingApplicationService() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        NotificationEventListener listener = eventListener(service);

        List.of(Map.<String, String>of(), Map.of("tenantId", "0"), Map.of("tenantId", "-1"))
                .forEach(context -> assertThatThrownBy(() -> listener.onEvent(eventEnvelope(
                        "evt-invalid-tenant-" + context,
                        context
                ))).isInstanceOf(IllegalArgumentException.class));

        verifyNoInteractions(service);
    }

    @Test
    void eventListenerRejectsMissingOrMalformedSourceAppContextWithoutCallingApplicationService() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        NotificationEventListener listener = eventListener(service);

        List.of(
                Map.of("tenantId", "2"),
                trustedContext("2", null, Map.of("sourceAppId", "0")),
                trustedContext("2", null, Map.of("sourceAppCode", " ")),
                trustedContext("2", null, Map.of("sourceAppVersion", "-1"))
        ).forEach(context -> assertThatThrownBy(() -> listener.onEvent(eventEnvelope(
                "evt-invalid-app-" + context,
                context
        ))).isInstanceOf(IllegalArgumentException.class));

        verifyNoInteractions(service);
    }

    @Test
    void actionListenerRejectsMissingOrNonPositiveTenantWithoutCallingApplicationService() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        NotificationActionTriggerListener listener = actionListener(service);

        List.of(Map.<String, String>of(), Map.of("tenantId", "0"), Map.of("tenantId", "-1"))
                .forEach(context -> assertThatThrownBy(() -> listener.onAction(actionEnvelope(
                        "action-invalid-tenant-" + context,
                        context
                ))).isInstanceOf(IllegalArgumentException.class));

        verifyNoInteractions(service);
    }

    @Test
    void irrelevantEventStopsBeforeTrustedContextParsing() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);

        eventListener(service).onEvent(new EventEnvelope(
                "irrelevant-event",
                "unknown.event",
                1,
                "unknown",
                "unknown-1",
                CLOCK.instant(),
                Map.of(),
                Map.of()
        ));

        verifyNoInteractions(service);
    }

    @Test
    void nonNotificationActionStopsBeforeTrustedContextParsing() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);

        actionListener(service).onAction(new ActionTriggerEnvelope(
                "irrelevant-action",
                "workflow.internal.refresh",
                ActionOutcome.SUCCEEDED,
                1,
                "workflow",
                "workflow-1",
                CLOCK.instant(),
                Map.of(),
                Map.of()
        ));

        verifyNoInteractions(service);
    }

    @Test
    void eventListenerRejectsMalformedTrustedIdentityWithoutCallingApplicationService() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        NotificationEventListener listener = eventListener(service);

        invalidIdentityContexts().forEach((description, context) ->
                assertThatThrownBy(() -> listener.onEvent(eventEnvelope("evt-invalid-" + description, context)))
                        .as(description)
                        .isInstanceOf(IllegalArgumentException.class)
        );

        verifyNoInteractions(service);
    }

    @Test
    void actionListenerRejectsMalformedTrustedIdentityWithoutCallingApplicationService() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        NotificationActionTriggerListener listener = actionListener(service);

        invalidIdentityContexts().forEach((description, context) ->
                assertThatThrownBy(() -> listener.onAction(actionEnvelope("action-invalid-" + description, context)))
                        .as(description)
                        .isInstanceOf(IllegalArgumentException.class)
        );

        verifyNoInteractions(service);
    }

    @Test
    void eventListenerIgnoresInventedPrincipalKeys() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        when(service.createFromTrigger(any())).thenReturn(NotificationTriggerResult.noMatch());
        NotificationEventListener listener = eventListener(service);

        listener.onEvent(eventEnvelope(
                "evt-ignored-principal",
                trustedContext("1", "trace-event", Map.of(
                        "principalType", "SYS_USER",
                        "principalId", "0",
                        "principalName", "Creator"
                ))
        ));

        ArgumentCaptor<CreateNotificationFromTriggerCommand> command =
                ArgumentCaptor.forClass(CreateNotificationFromTriggerCommand.class);
        verify(service).createFromTrigger(command.capture());
        assertThat(command.getValue().context().actor().actorType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(command.getValue().context().actor().actorId()).isNull();
        assertThat(command.getValue().context().authMethod())
                .isEqualTo(io.saasforge.security.AuthenticationMethod.SYSTEM_EXECUTION);
        assertThat(command.getValue().context().executionReference()).isEqualTo("event:evt-ignored-principal");
        assertThat(command.getValue().context().roleCodes()).doesNotContain("SUPER_ADMIN");
    }

    @Test
    void eventListenerPropagatesNotFoundInsteadOfTreatingItAsNoMatch() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        NotificationException failure = new NotificationException(
                ErrorType.NOT_FOUND,
                "NOTIFICATION_NOT_FOUND",
                "real notification lookup failed"
        );
        when(service.createFromTrigger(any())).thenThrow(failure);
        NotificationEventListener listener = eventListener(service);

        assertThatThrownBy(() -> listener.onEvent(eventEnvelope("evt-not-found", "notification.test")))
                .isSameAs(failure);
    }

    @Test
    void actionListenerPropagatesInfrastructureFailureInsteadOfTreatingItAsNoMatch() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        IllegalStateException failure = new IllegalStateException("database unavailable");
        when(service.createFromTrigger(any())).thenThrow(failure);
        NotificationActionTriggerListener listener = actionListener(service);

        assertThatThrownBy(() -> listener.onAction(actionEnvelope("action-db-failure")))
                .isSameAs(failure);
    }

    @Test
    void unmatchedEventAndActionCreateNoRequestDeliveryOrAsyncDispatch() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        List<Long> scheduledDeliveryIds = new ArrayList<>();
        MessageDeliveryDispatchPort dispatchPort = (context, delivery) -> scheduledDeliveryIds.add(delivery.id());
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                dispatchPort
        );

        eventListener(service).onEvent(eventEnvelope("evt-no-match", "unknown.event"));
        actionListener(service).onAction(actionEnvelope("action-no-match"));

        assertThat(repository.findRequestByIdempotencyKey(1L, 1L, "unknown.event:evt-no-match")).isEmpty();
        assertThat(repository.findRequestByIdempotencyKey(1L, 1L, "workflow.node.submit:action-no-match")).isEmpty();
        assertThat(scheduledDeliveryIds).isEmpty();
    }

    @Test
    void sendJobHandlerDispatchesDelivery() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel channel = new RecordingChannel(MessageChannel.EMAIL);
        NotificationApplicationService service = newService(repository, List.of(channel));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand(MessageChannel.EMAIL, "payment_notice_email")).id()
        ));
        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "bill",
                "bill-1",
                Map.of("amount", "1000"),
                List.of(new TemplateBinding(MessageChannel.EMAIL, template.templateCode(), true)),
                fixedRecipients(RecipientType.EMAIL_ADDRESS, null, EMAIL_HASH, "c***@example.com", MessageChannel.EMAIL),
                "manual-email-1",
                0
        ));
        Long deliveryId = request.deliveries().getFirst().id();
        NotificationSendJobHandler handler = new NotificationSendJobHandler(service, appContextResolver());

        AsyncJobResult result = handler.handle(AsyncJob.create(
                1L,
                1L,
                9001L,
                NotificationSendJobHandler.JOB_TYPE,
                AsyncJobMessageDeliveryDispatchPort.BIZ_TYPE,
                String.valueOf(deliveryId),
                Map.of("deliveryId", String.valueOf(deliveryId)),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                null,
                null,
                CLOCK.instant()
        ));

        assertThat(result.succeeded()).isTrue();
        assertThat(repository.findDeliveryById(1L, deliveryId))
                .get()
                .extracting("status")
                .isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(channel.sent).singleElement()
                .extracting(SendMessageCommand::deliveryId)
                .isEqualTo(deliveryId);
    }

    @Test
    void sendJobHandlerRestoresSecurityContextFromJobSourceApp() {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        MessageDelivery sentDelivery = MessageDelivery.pending(
                7001L,
                7L,
                6001L,
                MessageChannel.EMAIL,
                5001L,
                "app-b_notice",
                1,
                RecipientType.EMAIL_ADDRESS,
                null,
                EMAIL_HASH,
                "c***@example.com",
                "通知",
                "正文",
                0,
                CLOCK.instant()
        ).markSending(CLOCK.instant()).markSent("smtp", 9101L, "mail-1", "ACCEPTED", CLOCK.instant());
        when(service.dispatchDeliveryForJob(any())).thenReturn(new NotificationApplicationService.DeliveryDispatchOutcome(sentDelivery, false));
        NotificationSendJobHandler handler = new NotificationSendJobHandler(service, appContextResolver());

        AsyncJobResult result = handler.handle(AsyncJob.create(
                7L,
                2L,
                9003L,
                NotificationSendJobHandler.JOB_TYPE,
                AsyncJobMessageDeliveryDispatchPort.BIZ_TYPE,
                "7001",
                Map.of("deliveryId", "7001"),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                null,
                "trace-app-b",
                CLOCK.instant()
        ));

        ArgumentCaptor<DispatchMessageDeliveryCommand> commandCaptor =
                ArgumentCaptor.forClass(DispatchMessageDeliveryCommand.class);
        verify(service).dispatchDeliveryForJob(commandCaptor.capture());
        assertThat(result.succeeded()).isTrue();
        assertThat(commandCaptor.getValue().context().tenantId()).isEqualTo(7L);
        assertThat(commandCaptor.getValue().context().appId()).isEqualTo(2L);
        assertThat(commandCaptor.getValue().context().appCode()).isEqualTo("app-b");
        assertThat(commandCaptor.getValue().context().traceId()).isEqualTo("trace-app-b");
    }

    @Test
    void sendJobHandlerReportsChannelFailureForAsyncRetry() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RejectingChannel(MessageChannel.EMAIL)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand(MessageChannel.EMAIL, "payment_notice_email_failed")).id()
        ));
        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "bill",
                "bill-2",
                Map.of("amount", "1000"),
                List.of(new TemplateBinding(MessageChannel.EMAIL, template.templateCode(), true)),
                fixedRecipients(RecipientType.EMAIL_ADDRESS, null, EMAIL_HASH, "c***@example.com", MessageChannel.EMAIL),
                "manual-email-2",
                0
        ));
        Long deliveryId = request.deliveries().getFirst().id();

        AsyncJobResult result = new NotificationSendJobHandler(service, appContextResolver()).handle(AsyncJob.create(
                1L,
                1L,
                9002L,
                NotificationSendJobHandler.JOB_TYPE,
                AsyncJobMessageDeliveryDispatchPort.BIZ_TYPE,
                String.valueOf(deliveryId),
                Map.of("deliveryId", String.valueOf(deliveryId)),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                null,
                null,
                CLOCK.instant()
        ));

        assertThat(result.succeeded()).isFalse();
        assertThat(repository.findDeliveryById(1L, deliveryId))
                .get()
                .satisfies(delivery -> {
                    assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.RETRYING);
                    assertThat(delivery.providerErrorCode()).isEqualTo("EMAIL_SEND_FAILED");
                });
    }

    @Test
    void eventListenerUsesEnvelopeSchemaVersionForMatchingRule() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand(MessageChannel.INBOX, "workflow_node_opened")).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow-node-opened",
                "流程节点打开通知",
                MessageTriggerKey.event("workflow.node-opened", 2),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", null, null, MessageChannel.INBOX),
                0
        ));
        NotificationEventListener listener = eventListener(service);

        listener.onEvent(new EventEnvelope(
                "evt-100",
                "workflow.node-opened",
                2,
                "workflow_node",
                "workflow-1",
                CLOCK.instant(),
                Map.of(
                        "nodeName", "KYC",
                        "bizType", "workflow_node",
                        "bizId", "workflow-1"
                ),
                trustedContext(
                        "1",
                        "trace-event",
                        Map.of(
                                "principalType", "SYS_USER",
                                "principalId", "1001"
                        )
                )
        ));

        assertThat(repository.findRequestByIdempotencyKey(1L, 1L, "workflow.node-opened:evt-100")).isPresent();
        Long requestId = repository.findRequestByIdempotencyKey(1L, 1L, "workflow.node-opened:evt-100")
                .orElseThrow()
                .id();
        assertThat(repository.findDeliveriesByRequestId(1L, requestId))
                .singleElement()
                .satisfies(delivery -> {
                    assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.PENDING);
                    assertThat(delivery.bodySnapshot()).isEqualTo("请处理 KYC");
                });
    }

    private static NotificationApplicationService newService(
            InMemoryNotificationRepository repository,
            List<MessageChannelPort> channelPorts
    ) {
        return newService(repository, channelPorts, org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class));
    }

    private static NotificationApplicationService newService(
            InMemoryNotificationRepository repository,
            List<MessageChannelPort> channelPorts,
            MessageDeliveryDispatchPort dispatchPort
    ) {
        AtomicLong ids = new AtomicLong(2000L);
        var publicationCatalog1 = new NotificationRuleCatalog(repository);
        return new NotificationApplicationService(
                repository,
                publicationCatalog1,
                ruleValidator(repository),
                new SimpleMessageTemplateRenderer(),
                channelPorts,
                dispatchPort,
                new MessageRecipientStrategyCatalog(List.of(new FixedRecipientsStrategyResolver())),
                new RecipientStrategyBindingJsonCodec(),
                new RecipientChannelPlanner(),
                ids::incrementAndGet,
                CLOCK,
                io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.create(repository, CLOCK)
        );
    }

    private static List<RecipientStrategyBinding> fixedRecipients(
            RecipientType recipientType,
            String recipientId,
            String addressHash,
            String addressMask,
            MessageChannel channel
    ) {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("recipientType", recipientType.name());
        if (recipientId != null || addressHash != null) {
            recipient.put("recipientId", recipientId == null ? addressHash : recipientId);
        }
        if (addressHash != null) {
            recipient.put("addressHash", addressHash);
        }
        if (addressMask != null) {
            recipient.put("addressMask", addressMask);
        }
        recipient.put("channels", List.of(channel.name()));
        return List.of(new RecipientStrategyBinding(
                "FIXED_RECIPIENTS",
                List.of(channel),
                true,
                Map.of("recipients", List.of(recipient))
        ));
    }

    private static NotificationEventListener eventListener(NotificationApplicationService service) {
        EventDefinitionProvider testProvider = new EventDefinitionProvider() {
            @Override
            public String sourceModule() {
                return "notification";
            }

            @Override
            public String providerId() {
                return "notification-adapter-test-events";
            }

            @Override
            public Collection<EventDefinition> definitions() {
                Map<String, EventFieldDefinition> fields = new LinkedHashMap<>();
                fields.put("safeValue", field("safeValue", false, false, true));
                fields.put("nodeName", field("nodeName", false, false, true));
                fields.put("bizType", field("bizType", true, true, false));
                fields.put("bizId", field("bizId", true, true, false));
                return List.of(
                        new EventDefinition(
                                "notification.test", "通知测试", "通知测试事件", "notification",
                                "notification_test", 1, true, fields
                        ),
                        new EventDefinition(
                                "notification.broadcast", "广播通知", "广播通知事件", "notification",
                                "notification", 1, true,
                                Map.of("safeValue", field("safeValue", true, false, true))
                        ),
                        new EventDefinition(
                                "workflow.node-opened", "节点打开", "节点打开事件", "notification",
                                "workflow_node", 2, true, fields
                        )
                );
            }
        };
        return new NotificationEventListener(
                service,
                new DefaultEventCatalog(List.of(new PaymentEventDefinitionProvider(), testProvider)),
                appContextResolver()
        );
    }

    private static NotificationActionTriggerListener actionListener(NotificationApplicationService service) {
        ActionDefinitionProvider provider = new ActionDefinitionProvider() {
            @Override
            public String sourceModule() {
                return "notification";
            }

            @Override
            public String providerId() {
                return "notification-adapter-test-actions";
            }

            @Override
            public Collection<ActionDefinition> definitions() {
                return List.of(
                        new ActionDefinition(
                                "workflow.node.submit", "提交节点", "提交节点", "notification",
                                ActionOutcome.SUCCEEDED, 1, true, Map.of()
                        ),
                        new ActionDefinition(
                                "workflow.node.submit", "提交节点 v2", "提交节点 v2", "notification",
                                ActionOutcome.SUCCEEDED, 2, true, Map.of()
                        ),
                        new ActionDefinition(
                                "workflow.internal.refresh", "内部刷新", "内部刷新", "notification",
                                ActionOutcome.SUCCEEDED, 1, false, Map.of()
                        )
                );
            }
        };
        return new NotificationActionTriggerListener(service, new DefaultActionCatalog(List.of(provider)), appContextResolver());
    }

    private static EventEnvelope eventEnvelope(String eventId, String eventType) {
        return new EventEnvelope(
                eventId,
                eventType,
                1,
                "notification_test",
                "test-1",
                CLOCK.instant(),
                Map.of("safeValue", "value", "bizType", "notification_test", "bizId", "test-1"),
                trustedContext("1", "trace-event")
        );
    }

    private static EventEnvelope eventEnvelope(String eventId, Map<String, String> context) {
        return new EventEnvelope(
                eventId,
                "notification.test",
                1,
                "notification_test",
                "test-1",
                CLOCK.instant(),
                Map.of("safeValue", "value", "bizType", "notification_test", "bizId", "test-1"),
                context
        );
    }

    private static ActionTriggerEnvelope actionEnvelope(String triggerId) {
        return new ActionTriggerEnvelope(
                triggerId,
                "workflow.node.submit",
                ActionOutcome.SUCCEEDED,
                1,
                "workflow_node",
                "workflow-1",
                CLOCK.instant(),
                Map.of("safeValue", "value"),
                trustedContext("1", "trace-action")
        );
    }

    private static ActionTriggerEnvelope actionEnvelope(String triggerId, Map<String, String> context) {
        return new ActionTriggerEnvelope(
                triggerId,
                "workflow.node.submit",
                ActionOutcome.SUCCEEDED,
                1,
                "workflow_node",
                "workflow-1",
                CLOCK.instant(),
                Map.of("safeValue", "value"),
                context
        );
    }

    private static Map<String, Map<String, String>> invalidIdentityContexts() {
        return Map.of(
                "tenant-id", trustedContext("not-a-number", null, Map.of()),
                "source-app", trustedContext("1", null, Map.of("sourceAppId", "not-a-number"))
        );
    }

    private static Map<String, String> trustedContext(String tenantId, String traceId) {
        return trustedContext(tenantId, traceId, Map.of());
    }

    private static Map<String, String> trustedContext(
            String tenantId,
            String traceId,
            Map<String, String> overrides
    ) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("executionScope", "APP");
        values.put("tenantId", tenantId);
        values.put("sourceAppId", "1");
        values.put("sourceAppCode", "app-one");
        values.put("sourceAppName", "App One");
        values.put("sourceAppVersion", "0");
        if (traceId != null) {
            values.put("traceId", traceId);
        }
        values.putAll(overrides);
        return Map.copyOf(values);
    }

    private static AppContextResolver appContextResolver() {
        return appId -> {
            if (Long.valueOf(2L).equals(appId)) {
                return new AppContext(2L, "app-b", "Secondary App", 0L);
            }
            return new AppContext(1L, "app-one", "App One", 0L);
        };
    }

    private static List<String> captureFineLogs(Class<?> source, Runnable action) {
        Logger logger = Logger.getLogger(source.getName());
        Level previousLevel = logger.getLevel();
        boolean previousUseParentHandlers = logger.getUseParentHandlers();
        RecordingLogHandler handler = new RecordingLogHandler();
        logger.setLevel(Level.FINE);
        logger.setUseParentHandlers(false);
        logger.addHandler(handler);
        try {
            action.run();
            return List.copyOf(handler.messages);
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
            logger.setUseParentHandlers(previousUseParentHandlers);
        }
    }

    private static CreateMessageTemplateCommand templateCommand(MessageChannel channel, String templateCode) {
        return new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                templateCode,
                "通知模板",
                channel,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "待处理事项",
                "请处理 {{nodeName}}",
                null,
                "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                "{}"
        );
    }

    private static MessageTemplate publishedSmsTemplate(Long id, Long tenantId, String bodyTemplate, int version) {
        return publishedSmsTemplate(id, 1L, tenantId, bodyTemplate, version);
    }

    private static MessageTemplate publishedSmsTemplate(
            Long id,
            Long appId,
            Long tenantId,
            String bodyTemplate,
            int version
    ) {
        return MessageTemplate.draft(
                id,
                appId,
                tenantId,
                "verification_sms_code",
                "短信验证码",
                MessageChannel.SMS,
                MessageType.VERIFICATION,
                "zh-CN",
                version,
                null,
                bodyTemplate,
                "SMS_151547785",
                "{\"code\":{\"type\":\"STRING\",\"required\":true}}",
                "{}",
                1001L,
                Instant.parse("2026-08-28T00:00:00Z")
        ).publish(
                1001L,
                Instant.parse("2026-08-28T00:01:00Z")
        );
    }

    private static MessageEventRule eventRule(
            Long id,
            Long tenantId,
            MessageEventRuleStatus status,
            int priority,
            MessageTriggerKey triggerKey
    ) {
        return eventRule(id, 1L, tenantId, status, priority, triggerKey);
    }

    private static MessageEventRule eventRule(
            Long id,
            Long appId,
            Long tenantId,
            MessageEventRuleStatus status,
            int priority,
            MessageTriggerKey triggerKey
    ) {
        MessageEventRule rule = MessageEventRule.enabled(
                id,
                appId,
                tenantId,
                "verification_sms_code_rule",
                "短信验证码规则",
                triggerKey,
                priority,
                "{}",
                "[]",
                "[]",
                "{}",
                "{}",
                "channel_onboarding_application",
                null,
                1001L,
                Instant.parse("2026-08-28T00:00:00Z")
        );
        return status == MessageEventRuleStatus.DISABLED
                ? rule.disable(
                        1001L,
                        Instant.parse("2026-08-28T00:01:00Z")
                )
                : rule;
    }

    private static SecurityContext adminContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "trace-test"
        );
    }

    private static MessageRuleValidator ruleValidator(InMemoryNotificationRepository repository) {
        EventDefinitionProvider provider = new EventDefinitionProvider() {
            @Override
            public String sourceModule() {
                return "workflow";
            }

            @Override
            public String providerId() {
                return "notification-messaging-test-events";
            }

            @Override
            public Collection<EventDefinition> definitions() {
                Map<String, EventFieldDefinition> fields = new LinkedHashMap<>();
                fields.put("nodeName", field("nodeName", true, false, true));
                fields.put("bizType", field("bizType", true, true, false));
                fields.put("bizId", field("bizId", true, true, false));
                return List.of(new EventDefinition(
                        "workflow.node-opened",
                        "流程节点打开",
                        "流程节点打开事件",
                        "workflow",
                        "workflow_node",
                        2,
                        true,
                        fields
                ));
            }
        };
        return new MessageRuleValidator(
                new DefaultEventCatalog(List.of(provider)),
                new DefaultActionCatalog(List.of()),
                repository,
                new TemplateVariableSchemaParser()
        );
    }

    private static EventFieldDefinition field(
            String name,
            boolean required,
            boolean conditionAllowed,
            boolean templateAllowed
    ) {
        return new EventFieldDefinition(
                name,
                EventFieldType.STRING,
                required,
                conditionAllowed,
                templateAllowed,
                false,
                name + " field"
        );
    }

    private static final class RecordingChannel implements MessageChannelPort {

        private final MessageChannel channel;
        private final List<SendMessageCommand> sent = new ArrayList<>();

        private RecordingChannel(MessageChannel channel) {
            this.channel = channel;
        }

        @Override
        public MessageChannel channel() {
            return channel;
        }

        @Override
        public SendMessageResult send(SendMessageCommand command) {
            sent.add(command);
            return new SendMessageResult(true, "provider-" + command.deliveryId(), "ACCEPTED", null, null);
        }
    }

    private static final class RejectingChannel implements MessageChannelPort {

        private final MessageChannel channel;

        private RejectingChannel(MessageChannel channel) {
            this.channel = channel;
        }

        @Override
        public MessageChannel channel() {
            return channel;
        }

        @Override
        public SendMessageResult send(SendMessageCommand command) {
            return new SendMessageResult(false, null, "REJECTED", "EMAIL_SEND_FAILED", "SMTP email delivery failed");
        }
    }

    private static final class RecordingLogHandler extends Handler {

        private final List<String> messages = new ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            if (record.getLevel() == Level.FINE) {
                messages.add(record.getMessage());
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
