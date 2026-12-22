package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.error.ErrorType;
import io.saasforge.event.action.ActionDefinition;
import io.saasforge.event.action.ActionDefinitionProvider;
import io.saasforge.event.action.ActionOutcome;
import io.saasforge.event.action.DefaultActionCatalog;
import io.saasforge.event.catalog.DefaultEventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.notification.adapter.memory.InMemoryNotificationRepository;
import io.saasforge.notification.application.MessageTemplateListItem;
import io.saasforge.notification.domain.InboxMessage;
import io.saasforge.notification.domain.InboxMessageStatus;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.application.context.NotificationContextEnrichmentBinding;
import io.saasforge.notification.application.context.NotificationContextEnrichmentContext;
import io.saasforge.notification.application.context.NotificationContextEnrichmentDefinition;
import io.saasforge.notification.application.context.NotificationContextEnrichmentJsonCodec;
import io.saasforge.notification.application.context.NotificationContextEnrichmentVariable;
import io.saasforge.notification.application.context.NotificationContextEnricherCatalog;
import io.saasforge.notification.application.email.EmailChannelPayloadCodec;
import io.saasforge.notification.application.email.EmailHtmlSanitizer;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.application.email.EmailTemplateInputResolver;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.FixedRecipientsStrategyResolver;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.RecipientChannelPlanner;
import io.saasforge.notification.application.recipient.RecipientStrategyBindingJsonCodec;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition;
import io.saasforge.notification.application.recipient.RecipientStrategyConfigValidator;
import io.saasforge.notification.application.recipient.TriggerFieldRecipientStrategyResolver;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyCatalog;
import io.saasforge.notification.application.templateroute.sms.DefaultSmsPhoneRegionClassifier;
import io.saasforge.notification.application.templateroute.sms.SmsRegionTemplateRouteStrategyResolver;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;
import io.saasforge.notification.port.EmailAttachmentContent;
import io.saasforge.notification.port.EmailAttachmentDescriptor;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.EmailAttachmentFileReference;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.MessageDeliveryDispatchPort;
import io.saasforge.notification.port.NotificationContextEnricherPort;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SmsProviderSendMode;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class NotificationApplicationServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-09T00:00:00Z"), ZoneOffset.UTC);
    private static final String EMAIL_HASH =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String PHONE_HASH =
            "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";

    @Test
    void stoppedTaskClosesPendingOrRetryingDeliveryWithoutChangingSuccessfulEffects() {
        for (boolean failedAttempt : List.of(false, true)) {
            var repository = new InMemoryNotificationRepository();
            var channel = new RecordingChannel(MessageChannel.INBOX,
                    new SendMessageResult(false, null, "FAILED", "TEMPORARY", "retry"));
            var service = newService(repository, List.of(channel));
            var template = service.publishTemplate(new PublishMessageTemplateCommand(adminContext(), MetadataScope.TENANT,
                    service.createTemplate(templateCommand("stopped-task")).id()));
            var created = service.sendManual(new SendManualNotificationCommand(adminContext(), MessageType.TRANSACTIONAL,
                    "technical", "stopped-task", Map.of("nodeName", "Recovery"),
                    List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                    fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX), "stopped-task-key", 0));
            Long id = created.deliveries().getFirst().id();
            if (failedAttempt) {
                assertThat(service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), id)).status())
                        .isEqualTo(MessageDeliveryStatus.RETRYING);
            }
            service.failDeliveryFromStoppedJob(adminContext(), id, "NOTIFICATION_JOB_TIMEOUT");
            var terminal = repository.findDeliveryById(1L, id).orElseThrow();
            assertThat(terminal.status()).isEqualTo(MessageDeliveryStatus.FAILED);
            assertThat(terminal.attempts()).isEqualTo(failedAttempt ? 1 : 0);
            assertThat(channel.sent).hasSize(failedAttempt ? 1 : 0);
            service.failDeliveryFromStoppedJob(adminContext(), id, "NOTIFICATION_JOB_TIMEOUT");
            assertThat(repository.findDeliveryById(1L, id)).contains(terminal);
        }
    }

    @Test
    void lateOrdinaryProviderFailureCannotOverwriteNewerSuccessOrDuplicateInbox() {
        var repository = new InMemoryNotificationRepository();
        var serviceReference = new java.util.concurrent.atomic.AtomicReference<NotificationApplicationService>();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        MessageChannelPort channel = new MessageChannelPort() {
            @Override public MessageChannel channel() { return MessageChannel.INBOX; }
            @Override public SendMessageResult send(SendMessageCommand command) {
                if (calls.incrementAndGet() == 1) {
                    // A recovered attempt completes while the old provider call is still outstanding.
                    serviceReference.get().dispatchDelivery(new DispatchMessageDeliveryCommand(
                            adminContext(), command.deliveryId()));
                    return new SendMessageResult(false, null, "FAILED", "LATE_FAILURE", "old attempt");
                }
                return new SendMessageResult(true, "accepted-new-attempt", "ACCEPTED", null, null);
            }
        };
        NotificationApplicationService service = newService(repository, List.of(channel));
        serviceReference.set(service);
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), MetadataScope.TENANT, service.createTemplate(templateCommand("late-ordinary")).id()));
        var created = service.sendManual(new SendManualNotificationCommand(adminContext(), MessageType.TRANSACTIONAL,
                "technical", "late-result", Map.of("nodeName", "Recovery"),
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX), "late-result-key", 0));
        Long id = created.deliveries().getFirst().id();

        MessageDelivery result = service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), id));

        assertThat(result.status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(repository.findDeliveryById(1L, id).orElseThrow().providerMessageId())
                .isEqualTo("accepted-new-attempt");
        assertThat(repository.findInboxByRecipient(1L, RecipientType.CUSTOMER, "5001")).hasSize(1);
        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), id));
        assertThat(calls).hasValue(2);
        service.failDeliveryFromStoppedJob(adminContext(), id, "NOTIFICATION_JOB_TIMEOUT");
        assertThat(repository.findDeliveryById(1L, id).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.SENT);
    }

    @Test
    void triggerNotificationUsesNewTransaction() throws Exception {
        Transactional transactional = NotificationApplicationService.class
                .getMethod("createFromTrigger", CreateNotificationFromTriggerCommand.class)
                .getAnnotation(Transactional.class);

        assertThat(transactional).isNotNull();
        assertThat(transactional.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
    }

    @Test
    void triggerNotificationCanUseCurrentTransaction() throws Exception {
        Transactional transactional = NotificationApplicationService.class
                .getMethod("createFromTriggerInCurrentTransaction", CreateNotificationFromTriggerCommand.class)
                .getAnnotation(Transactional.class);

        assertThat(transactional).isNotNull();
        assertThat(transactional.propagation()).isEqualTo(Propagation.REQUIRED);
    }

    @Test
    void rejectsConfigurationWritesFromCustomerGrantAndUnregisteredExecutions() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        List<SecurityContext> contexts = List.of(customerContext(), grantContext(),
                SecurityContext.systemExecution(tenantContext(), adminContext().appContext(), "trace-config",
                        "test-execution:notification-config"),
                SecurityContext.anonymousRequest(tenantContext(), adminContext().appContext(), "trace-config",
                        "test-request:notification-config", Set.of()));
        for (SecurityContext context : contexts) {
            CreateMessageTemplateCommand command = templateCommand();
            assertThatThrownBy(() -> service.createTemplate(new CreateMessageTemplateCommand(context, io.saasforge.metadata.MetadataScope.TENANT,
                    command.templateCode(), command.templateName(), command.channels(), command.messageType(),
                    command.contentFormat(), command.languageTag(), command.version(), command.subjectTemplate(),
                    command.bodyTemplate(), command.providerTemplateId(), command.variablesSchema(), command.configPayload())))
                    .isInstanceOf(NotificationException.class).hasMessageContaining("registered system user");
            assertThatThrownBy(() -> io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(context, io.saasforge.metadata.MetadataScope.TENANT,
                    "rule", "Rule", MessageTriggerKey.event("foundation.changed", 1), null, null,
                    List.of(), List.of(), List.of(), 10, 0, null)))
                    .isInstanceOf(NotificationException.class).hasMessageContaining("registered system user");
            assertThat(repository.countTemplates(1L, 1L, null, null, null)).isZero();
            assertThat(repository.countEventRules(1L, 1L, null, null)).isZero();
        }
    }

    @Test
    void createsAndPublishesTemplate() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));

        MessageTemplate draft = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow_node_opened",
                "流程节点打开",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "待处理事项",
                "请处理 {{nodeName}}",
                null,
                "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                "{}"
        ));
        assertThat(draft.publishedBy()).isNull();
        assertThat(draft.publishedAt()).isNull();
        MessageTemplate published = service.publishTemplate(new PublishMessageTemplateCommand(maintenanceContext(2001L), io.saasforge.metadata.MetadataScope.TENANT, draft.id()));

        assertThat(published.createdBy()).isEqualTo(1001L);
        assertThat(published.updatedBy()).isEqualTo(2001L);
        assertThat(published.publishedBy()).isEqualTo(2001L);
        assertThat(published.versionNo()).isEqualTo(1L);
        assertThat(published.status()).isEqualTo(MessageTemplateStatus.PUBLISHED);
        assertThat(repository.findPublishedTemplate(1L, 1L, "workflow_node_opened", MessageChannel.INBOX))
                .contains(published);
    }

    @Test
    void exactPublicationRejectsStaleContentAndWrongOwner() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate draft = service.createTemplate(new CreateMessageTemplateCommand(adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "exact", "Exact", MessageChannel.INBOX, MessageType.TRANSACTIONAL, "zh-HK", 1,
                "Subject", "Body", null, "{}", "{}"));
        assertThatThrownBy(() -> service.publishExactTemplate(adminContext(), "exact", draft.id(), null, draft.versionNo()))
                .isInstanceOf(NotificationException.class);
        assertThatThrownBy(() -> service.publishExactTemplate(adminContext(), "exact", draft.id(), 1L, draft.versionNo() + 1))
                .isInstanceOf(NotificationException.class);
        assertThat(repository.findTemplateById(1L, 1L, draft.id()).orElseThrow().status()).isEqualTo(MessageTemplateStatus.DRAFT);
        var published = service.publishExactTemplate(adminContext(), "exact", draft.id(), 1L, draft.versionNo());
        assertThat(published.status()).isEqualTo(MessageTemplateStatus.PUBLISHED);
        assertThat(published.publishedBy()).isEqualTo(1001L);
    }

    @Test
    void bothAuthorPublicationEntriesValidateTheCompleteNativeDefinitionBeforeSaving() {
        var repository = new InMemoryNotificationRepository();
        var service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        var invalid = MessageTemplate.draft(9001L, 1L, 1L, "invalid-native", "Invalid", List.of(MessageChannel.INBOX),
                MessageType.TRANSACTIONAL, MessageContentFormat.PLAIN_TEXT, "zh-CN", 1, "Subject", "{{missing}}", null,
                "{}", "{\"providerRoute\":\"SOURCE_SMS_ROUTE\"}", 1001L, java.time.Instant.now());
        repository.saveTemplate(invalid);
        assertThatThrownBy(() -> service.publishTemplate(new PublishMessageTemplateCommand(adminContext(), io.saasforge.metadata.MetadataScope.TENANT, invalid.id())))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.publishExactTemplate(adminContext(), invalid.templateCode(), invalid.id(), 1L, invalid.versionNo()))
                .isInstanceOf(RuntimeException.class);
        assertThat(repository.findTemplateById(1L, 1L, invalid.id())).contains(invalid);
    }

    @Test
    void createsTemplateWithGeneratedCodeAndDefaultMetadata() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));

        MessageTemplate draft = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                null,
                "流程节点打开",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                null,
                null,
                "待处理事项",
                "请处理 {{nodeName}}",
                null,
                "{}",
                "{}"
        ));

        assertThat(draft.templateCode()).isEqualTo("LIUCHENGJIEDIANDAKAI");
        assertThat(draft.languageTag()).isEqualTo("zh-HK");
        assertThat(draft.version()).isEqualTo(1);
        assertThat(draft.providerTemplateId()).isNull();
    }

    @Test
    void createsTemplateWithMultipleChannelsInOneRecord() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(
                        new RecordingChannel(MessageChannel.INBOX),
                        new RecordingChannel(MessageChannel.EMAIL)
                )
        );

        MessageTemplate inbox = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                null,
                "流程节点提醒",
                List.of(MessageChannel.INBOX, MessageChannel.EMAIL),
                MessageType.TRANSACTIONAL,
                null,
                null,
                "待处理提醒",
                "请处理 {{nodeName}}",
                null,
                "{}",
                "{}"
        ));

        assertThat(inbox.templateCode()).isEqualTo("LIUCHENGJIEDIANTIXING");
        assertThat(inbox.channels()).containsExactly(MessageChannel.INBOX, MessageChannel.EMAIL);
        assertThat(repository.findTemplateById(1L, 1L, inbox.id())).contains(inbox);
    }

    @Test
    void rejectsContentFormatUnsupportedByOneSelectedChannelWithStableError() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(
                new RecordingChannel(MessageChannel.EMAIL),
                new RecordingChannel(MessageChannel.SMS)
        ));

        assertThatThrownBy(() -> service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "mixed",
                "Mixed",
                List.of(MessageChannel.EMAIL, MessageChannel.SMS),
                MessageType.TRANSACTIONAL,
                MessageContentFormat.MARKDOWN,
                "zh-CN",
                1,
                "Title",
                "**Body**",
                null,
                "{}",
                "{}"
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_CONTENT_FORMAT_UNSUPPORTED"));
    }

    @Test
    void createsTemplateWithExplicitFormatAndPreservesCurrentConfiguration() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.EMAIL))
        );

        MessageTemplate created = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "markdown_email",
                "Markdown email",
                MessageChannel.EMAIL,
                MessageType.TRANSACTIONAL,
                MessageContentFormat.MARKDOWN,
                "zh-CN",
                1,
                "Title",
                "**Body**",
                null,
                "{}",
                "{\"email\":{\"signature\":{\"mode\":\"NONE\"}},"
                        + "\"providerRoute\":\"ALIYUN_GLOBAL\"}"
        ));

        assertThat(created.contentFormat()).isEqualTo(MessageContentFormat.MARKDOWN);
        assertThat(created.configPayload()).isEqualTo(
                "{\"email\":{\"signature\":{\"mode\":\"NONE\"}},\"providerRoute\":\"ALIYUN_GLOBAL\"}"
        );
    }

    @Test
    void listsTemplatesByCurrentTenantWithFiltersAndPagination() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate first = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow_node_opened",
                "流程节点打开",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "待处理事项",
                "请处理 {{nodeName}}",
                null,
                "{\"nodeName\":{\"type\":\"STRING\",\"required\":true}}",
                "{}"
        ));
        MessageTemplate second = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow_node_reminded",
                "流程节点提醒",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "待处理提醒",
                "请尽快处理 {{nodeName}}",
                null,
                "{\"nodeName\":{\"type\":\"STRING\",\"required\":true}}",
                "{}"
        ));
        service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "payment_sms",
                "付款短信",
                MessageChannel.SMS,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                null,
                "请付款",
                null,
                "{}",
                "{}"
        ));
        repository.saveTemplate(MessageTemplate.draft(
                9001L,
                1L,
                2L,
                "workflow_node_hidden",
                "其他租户流程模板",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "隐藏",
                "隐藏",
                null,
                "{}",
                "{}",
                1001L,
                Instant.parse("2026-07-09T00:00:00Z")
        ));

        MessageTemplatePage page = service.listTemplates(new ListMessageTemplatesQuery(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow",
                MessageChannel.INBOX,
                MessageTemplateStatus.DRAFT,
                2,
                1
        ));

        assertThat(page.total()).isEqualTo(2L);
        assertThat(page.items()).extracting(MessageTemplateListItem::template).containsExactly(first);
        assertThat(second.updatedAt()).isAfterOrEqualTo(first.updatedAt());
    }

    @Test
    void listsOneHeadVersionPerTemplateCodeAndExposesLivePublishedVersion() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.SMS)));
        MessageTemplate published = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "verification_sms_code",
                        "验证码短信",
                        MessageChannel.SMS,
                        MessageType.VERIFICATION,
                        "zh-CN",
                        1,
                        null,
                        "您的验证码是 {{code}}",
                        "SMS_1",
                        "{\"code\":{\"type\":\"STRING\",\"required\":true}}",
                        "{\"providerSendMode\":\"TEMPLATE_CODE\",\"providerParameterKeys\":[\"code\"]}"
                )).id()
        ));
        MessageTemplate draftV2 = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "verification_sms_code",
                "验证码短信 v2",
                MessageChannel.SMS,
                MessageType.VERIFICATION,
                "zh-CN",
                2,
                null,
                "您的验证码是 {{code}}，请勿泄露",
                "SMS_1",
                "{\"code\":{\"type\":\"STRING\",\"required\":true}}",
                "{\"providerSendMode\":\"TEMPLATE_CODE\",\"providerParameterKeys\":[\"code\"]}"
        ));

        MessageTemplatePage headPage = service.listTemplates(new ListMessageTemplatesQuery(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "verification",
                MessageChannel.SMS,
                null,
                1,
                20
        ));
        assertThat(headPage.total()).isEqualTo(1L);
        assertThat(headPage.items()).hasSize(1);
        assertThat(headPage.items().getFirst().template()).isEqualTo(draftV2);
        assertThat(headPage.items().getFirst().livePublishedVersion()).isEqualTo(1);
        assertThat(headPage.items().getFirst().latestVersion()).isEqualTo(2);
        assertThat(headPage.items().getFirst().versionCount()).isEqualTo(2);

        MessageTemplatePage publishedPage = service.listTemplates(new ListMessageTemplatesQuery(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                null,
                MessageChannel.SMS,
                MessageTemplateStatus.PUBLISHED,
                1,
                20
        ));
        assertThat(publishedPage.total()).isEqualTo(1L);
        assertThat(publishedPage.items().getFirst().template()).isEqualTo(published);
        assertThat(publishedPage.items().getFirst().livePublishedVersion()).isEqualTo(1);

        List<MessageTemplate> versions = service.listTemplateVersions(adminContext(), io.saasforge.metadata.MetadataScope.TENANT, "verification_sms_code");
        assertThat(versions).extracting(MessageTemplate::version).containsExactly(2, 1);
    }

    @Test
    void updatesDraftTemplateForCurrentTenant() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate draft = service.createTemplate(templateCommand());

        MessageTemplate updated = service.updateTemplate(new UpdateMessageTemplateCommand(
                maintenanceContext(2001L), io.saasforge.metadata.MetadataScope.TENANT,
                draft.id(),
                draft.templateCode(),
                "流程节点提醒",
                MessageChannel.EMAIL,
                MessageType.OPERATIONS,
                "zh-HK",
                draft.version(),
                "待处理提醒",
                "请尽快处理 {{nodeName}}",
                "email-template-1",
                "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                "{}"
        ));

        assertThat(updated.createdBy()).isEqualTo(1001L);
        assertThat(updated.updatedBy()).isEqualTo(2001L);
        assertThat(updated.publishedBy()).isNull();
        assertThat(updated.id()).isEqualTo(draft.id());
        assertThat(updated.templateCode()).isEqualTo(draft.templateCode());
        assertThat(updated.templateName()).isEqualTo("流程节点提醒");
        assertThat(updated.channels()).containsExactly(MessageChannel.EMAIL);
        assertThat(updated.messageType()).isEqualTo(MessageType.OPERATIONS);
        assertThat(updated.version()).isEqualTo(draft.version());
        assertThat(updated.versionNo()).isEqualTo(1L);
        assertThat(repository.findTemplateById(1L, 1L, draft.id())).contains(updated);
    }

    @Test
    void rejectsUpdatingPublishedTemplate() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate published = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));

        assertThatThrownBy(() -> service.updateTemplate(new UpdateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                published.id(),
                published.templateCode(),
                "流程节点修改",
                published.channels(),
                published.messageType(),
                published.languageTag(),
                published.version(),
                published.subjectTemplate(),
                "不能修改已发布模板",
                published.providerTemplateId(),
                published.variablesSchema(),
                published.configPayload()
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("only draft template can be updated");
    }

    @Test
    void deletesTemplateByArchivingItForCurrentTenant() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate published = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));

        MessageTemplate archived = service.deleteTemplate(new DeleteMessageTemplateCommand(adminContext(), io.saasforge.metadata.MetadataScope.TENANT, published.id()));

        assertThat(archived.status()).isEqualTo(MessageTemplateStatus.ARCHIVED);
        assertThat(archived.versionNo()).isEqualTo(published.versionNo() + 1);
        assertThat(repository.findTemplateById(1L, 1L, published.id())).contains(archived);
        assertThat(repository.findPublishedTemplate(1L, 1L, published.templateCode(), published.primaryChannel())).isEmpty();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void providerResponseAfterTtlPreservesAcceptedFactsAndClosesUnacceptedSends(boolean providerAccepts) {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        Instant startedAt = clock.instant();
        var currentTime = new java.util.concurrent.atomic.AtomicReference<>(startedAt);
        Clock mutableClock = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return currentTime.get(); }
        };
        MessageChannelPort channel = new MessageChannelPort() {
            @Override public MessageChannel channel() { return MessageChannel.INBOX; }
            @Override public String providerCode() { return "test-slow-provider"; }
            @Override public SendMessageResult send(SendMessageCommand command) {
                currentTime.set(startedAt.plusSeconds(61));
                return new SendMessageResult(providerAccepts,"actual-provider-message",providerAccepts?"ACCEPTED":"FAILED",
                        providerAccepts?null:"TEMPORARY",providerAccepts?null:"retry");
            }
        };
        NotificationApplicationService service = newService(repository,new NotificationRuleCatalog(repository),List.of(channel),
                org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class),mutableClock);
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(adminContext(),
                io.saasforge.metadata.MetadataScope.TENANT,service.createTemplate(templateCommand()).id()));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service,
                new CreateMessageEventRuleCommand(adminContext(),io.saasforge.metadata.MetadataScope.TENANT,
                        "slow-secret-rule","Secret rule",MessageTriggerKey.event("workflow.node-opened",1),
                        "workflow_node","workflow-1",List.of(new TemplateBinding(MessageChannel.INBOX,template.templateCode(),true)),
                        fixedRecipients(RecipientType.CUSTOMER,"5001",MessageChannel.INBOX),0));
        var created=service.createFromTrigger(new CreateNotificationFromTriggerCommand(adminContext(),"slow-secret-event",
                MessageTriggerKey.event("workflow.node-opened",1),"workflow_node","workflow-1",
                Map.of("nodeName","986125"),"slow-secret-request",startedAt.plusSeconds(60))).requestResult();

        MessageDelivery result=service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(),created.deliveries().getFirst().id()));

        assertThat(result.status()).isEqualTo(providerAccepts?MessageDeliveryStatus.SENT:MessageDeliveryStatus.FAILED);
        assertThat(result.channelPayloadSnapshot()).isEqualTo(NotificationSecretCodec.ERASED);
        assertThat(result.bodySnapshot()).isEqualTo("[REDACTED]");
        if (providerAccepts) {
            assertThat(result.providerMessageId()).isEqualTo("actual-provider-message");
            assertThat(result.sentAt()).isEqualTo(startedAt.plusSeconds(61));
            assertThat(result.providerStatus()).isNull();
        } else {
            assertThat(result.providerErrorCode()).isEqualTo("NOTIFICATION_SECRET_EXPIRED");
        }
        assertThat(repository.findRequestById(1L,1L,created.request().id()).orElseThrow().variableSnapshot())
                .isEqualTo(NotificationSecretCodec.ERASED);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void lateProviderResultsCannotReviveAConcurrentlyExpiredSecret(boolean providerAccepts) {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageChannelPort channel = new MessageChannelPort() {
            @Override public MessageChannel channel() { return MessageChannel.INBOX; }
            @Override public String providerCode() { return "test-late-provider"; }
            @Override public SendMessageResult send(SendMessageCommand command) {
                // Deterministically pause the external operation while expiry commits first.
                MessageDelivery sending = repository.findDeliveryById(1L,command.deliveryId()).orElseThrow();
                repository.saveDelivery(sending.markFailedPermanently("NOTIFICATION_SECRET_EXPIRED",
                        "notification secret has expired",null,clock.instant())
                        .withSnapshots(null,"[REDACTED]",NotificationSecretCodec.ERASED));
                var request = repository.findRequestById(1L,1L,sending.requestId()).orElseThrow();
                repository.saveRequest(request.withVariableSnapshot(NotificationSecretCodec.ERASED));
                return new SendMessageResult(providerAccepts,"late-result",providerAccepts?"ACCEPTED":"FAILED",
                        providerAccepts?null:"TEMPORARY",providerAccepts?null:"retry");
            }
        };
        NotificationApplicationService service = newService(repository,List.of(channel));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(adminContext(),
                io.saasforge.metadata.MetadataScope.TENANT,service.createTemplate(templateCommand()).id()));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service,
                new CreateMessageEventRuleCommand(adminContext(),io.saasforge.metadata.MetadataScope.TENANT,
                        "late-secret-rule","Secret rule",MessageTriggerKey.event("workflow.node-opened",1),
                        "workflow_node","workflow-1",List.of(new TemplateBinding(MessageChannel.INBOX,template.templateCode(),true)),
                        fixedRecipients(RecipientType.CUSTOMER,"5001",MessageChannel.INBOX),0));
        var created=service.createFromTrigger(new CreateNotificationFromTriggerCommand(adminContext(),"late-secret-event",
                MessageTriggerKey.event("workflow.node-opened",1),"workflow_node","workflow-1",
                Map.of("nodeName","986125"),"late-secret-request",clock.instant().plusSeconds(60))).requestResult();
        Long deliveryId=created.deliveries().getFirst().id();

        MessageDelivery result=service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(),deliveryId));

        assertThat(result.status()).isEqualTo(MessageDeliveryStatus.FAILED);
        assertThat(result.channelPayloadSnapshot()).isEqualTo(NotificationSecretCodec.ERASED);
        MessageDelivery persisted=repository.findDeliveryById(1L,deliveryId).orElseThrow();
        assertThat(persisted.status()).isEqualTo(MessageDeliveryStatus.FAILED);
        assertThat(persisted.providerErrorCode()).isEqualTo("NOTIFICATION_SECRET_EXPIRED");
        assertThat(persisted.channelPayloadSnapshot()).isEqualTo(NotificationSecretCodec.ERASED);
        assertThat(repository.findRequestById(1L,1L,created.request().id()).orElseThrow().variableSnapshot())
                .isEqualTo(NotificationSecretCodec.ERASED);
    }

    @Test
    void stoppedSecretTasksEraseOnlyAfterTheLastActiveScopedDelivery() {
        var repository = org.mockito.Mockito.spy(new InMemoryNotificationRepository());
        var channel = new RecordingChannel(MessageChannel.INBOX);
        var service = newService(repository, List.of(channel));
        var template = service.publishTemplate(new PublishMessageTemplateCommand(adminContext(), MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()));
        var recipients = List.of(new RecipientStrategyBinding("FIXED_RECIPIENTS", List.of(MessageChannel.INBOX), true,
                Map.of("recipients", List.of(
                        Map.of("recipientType", "CUSTOMER", "recipientId", "5001", "channels", List.of("INBOX")),
                        Map.of("recipientType", "CUSTOMER", "recipientId", "5002", "channels", List.of("INBOX"))))));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service,
                new CreateMessageEventRuleCommand(adminContext(), MetadataScope.TENANT, "stopped-secret", "Secret rule",
                        MessageTriggerKey.event("workflow.node-opened", 1), "workflow_node", "workflow-1",
                        List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)), recipients, 0));
        var created = service.createFromTrigger(new CreateNotificationFromTriggerCommand(adminContext(), "stopped-secret-event",
                MessageTriggerKey.event("workflow.node-opened", 1), "workflow_node", "workflow-1",
                Map.of("nodeName", "986125"), "stopped-secret-request", clock.instant().plusSeconds(60))).requestResult();
        assertThat(created.deliveries()).hasSize(2);
        Long first = created.deliveries().getFirst().id();
        var before = repository.findDeliveryById(1L, first).orElseThrow();
        service.failDeliveryFromStoppedJob(adminContext(2L), first, "NOTIFICATION_JOB_TIMEOUT");
        service.failDeliveryFromStoppedJob(adminContext(1L, 2L), first, "NOTIFICATION_JOB_TIMEOUT");
        assertThat(repository.findDeliveryById(1L, first)).contains(before);
        service.failDeliveryFromStoppedJob(adminContext(), first, "NOTIFICATION_JOB_TIMEOUT");
        var lockingOrder = org.mockito.Mockito.inOrder(repository);
        lockingOrder.verify(repository).lockRequestForDeliveryRecovery(1L, 1L, created.request().id());
        lockingOrder.verify(repository).compareAndSetSecretDelivery(org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any());
        assertThat(repository.findDeliveryById(1L, first).orElseThrow().channelPayloadSnapshot()).isEqualTo(NotificationSecretCodec.ERASED);
        assertThat(repository.findRequestById(1L, 1L, created.request().id()).orElseThrow().variableSnapshot())
                .isNotEqualTo(NotificationSecretCodec.ERASED);
        service.failDeliveryFromStoppedJob(adminContext(), created.deliveries().getLast().id(), "NOTIFICATION_JOB_FAILED");
        assertThat(repository.findRequestById(1L, 1L, created.request().id()).orElseThrow().variableSnapshot())
                .isEqualTo(NotificationSecretCodec.ERASED);
        assertThat(channel.sent).isEmpty();
    }

    @Test
    void secretNotificationsStayEncryptedThroughRetryThenEraseAndKeepIdempotency(CapturedOutput output) {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        List<SendMessageCommand> sent = new ArrayList<>();
        MessageChannelPort channel = new MessageChannelPort() {
            @Override public MessageChannel channel() { return MessageChannel.INBOX; }
            @Override public String providerCode() { return "test-secret"; }
            @Override public SendMessageResult send(SendMessageCommand command) {
                sent.add(command);
                return sent.size() == 1 ? new SendMessageResult(false, null, "FAILED", "TEMPORARY", "retry")
                        : new SendMessageResult(true, "provider-1", "ACCEPTED", null, null);
            }
        };
        NotificationApplicationService service = newService(repository, List.of(channel));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service,
                new CreateMessageEventRuleCommand(adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "secret-rule", "Secret rule", MessageTriggerKey.event("workflow.node-opened", 1),
                        "workflow_node", "workflow-1", List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                        fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX), 0));
        var command = new CreateNotificationFromTriggerCommand(adminContext(), "secret-event",
                MessageTriggerKey.event("workflow.node-opened", 1), "workflow_node", "workflow-1",
                Map.of("nodeName", "986125"), "secret-request", clock.instant().plusSeconds(60));
        MessageRequestResult created = service.createFromTrigger(command).requestResult();
        Long id = created.deliveries().getFirst().id();
        assertThat(created.request().variableSnapshot()).doesNotContain("986125");
        assertThat(created.deliveries().getFirst().toString()).doesNotContain("986125");
        assertThat(service.getDeliveryView(adminContext(), id).delivery().channelPayloadSnapshot()).isEqualTo("{}");
        assertThatThrownBy(() -> service.getDeliveryView(adminContext(2L),id)).isInstanceOf(NotificationException.class);
        assertThatThrownBy(() -> service.getDeliveryView(adminContext(1L,2L),id)).isInstanceOf(NotificationException.class);
        assertThat(service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), id)).status()).isEqualTo(MessageDeliveryStatus.RETRYING);
        assertThat(repository.findDeliveryById(1L, id).orElseThrow().toString()).doesNotContain("986125");
        assertThat(service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), id)).status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(sent).hasSize(2).allSatisfy(value -> assertThat(value.body()).contains("986125"));
        assertThat(repository.findRequestById(1L, 1L, created.request().id()).orElseThrow().variableSnapshot()).isEqualTo(NotificationSecretCodec.ERASED);
        assertThat(repository.findDeliveryById(1L, id).orElseThrow().channelPayloadSnapshot()).isEqualTo(NotificationSecretCodec.ERASED);
        assertThat(repository.findInboxByRecipient(1L, RecipientType.CUSTOMER, "5001")).allSatisfy(inbox -> assertThat(inbox.content()).isEqualTo("[REDACTED]"));
        assertThat(service.createFromTrigger(command).status()).isEqualTo(NotificationTriggerStatus.DUPLICATE);
        repository.saveDelivery(repository.findDeliveryById(1L,id).orElseThrow()
                .markFailedPermanently("LATE_PROVIDER_FAILURE","986125",null,clock.instant()));
        service.batchDispatchDeliveries(new BatchDispatchMessageDeliveriesCommand(adminContext(),
                MessageDeliveryStatus.FAILED,MessageChannel.INBOX,null,null,null,10));
        assertThat(sent).hasSize(2);
        assertThat(output.getAll()).doesNotContain("986125");
    }

    @Test
    void createsFromTriggerAndDispatchesInboxDelivery(CapturedOutput output) {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel inboxChannel = new RecordingChannel(MessageChannel.INBOX);
        NotificationApplicationService service = newService(repository, List.of(inboxChannel));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow-node-opened",
                "流程节点打开通知",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "evt-1",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC")
        ));
        MessageRequestResult request = result.requestResult();

        assertThat(result.status()).isEqualTo(NotificationTriggerStatus.CREATED);
        assertThat(request.request().sourceEventId()).isEqualTo("evt-1");
        assertThat(request.request().sourceEventType()).isEqualTo("workflow.node-opened");
        assertThat(request.request().idempotencyKey()).isEqualTo("workflow.node-opened:evt-1");
        assertThat(request.deliveries()).singleElement()
                .satisfies(delivery -> {
                    assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.PENDING);
                    assertThat(delivery.bodySnapshot()).isEqualTo("请处理 KYC");
                });

        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), request.deliveries().getFirst().id()));

        assertThat(inboxChannel.sent).hasSize(1);
        assertThat(repository.findInboxByRecipient(1L, RecipientType.CUSTOMER, "5001"))
                .singleElement()
                .satisfies(inbox -> {
                    assertThat(inbox.title()).isEqualTo("待处理事项");
                    assertThat(inbox.content()).isEqualTo("请处理 KYC");
                    assertThat(inbox.status()).isEqualTo(InboxMessageStatus.UNREAD);
                });
        assertThat(output.getOut())
                .contains("notificationRequestCreated tenantId=1")
                .contains("sourceEventId=evt-1")
                .contains("sourceEventType=workflow.node-opened")
                .contains("bizType=workflow_node")
                .contains("bizId=workflow-1")
                .contains("deliveryCount=1")
                .contains("notificationDeliveryDispatched tenantId=1")
                .contains("channel=INBOX")
                .contains("templateCode=workflow_node_opened")
                .contains("recipientType=CUSTOMER")
                .contains("traceId=trace-test")
                .doesNotContain("请处理 KYC")
                .doesNotContain("5001");
    }

    @Test
    void createFromTriggerResolvesTriggerFieldRecipientBeforeTemplateVariableFiltering() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageRecipientStrategyCatalog catalog = new MessageRecipientStrategyCatalog(List.of(
                new FixedRecipientsStrategyResolver(),
                new TriggerFieldRecipientStrategyResolver()
        ));
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                catalog
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "payment_proof_approved_inbox",
                        "回单审核通过",
                        MessageChannel.INBOX,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        "回单已确认",
                        "{{nodeName}} 已审核通过",
                        null,
                        "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                        "{}"
                )).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "payment-proof-approved-inbox",
                "回单审核通过客户站内信",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "invoice",
                "invoice-1001",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                List.of(new RecipientStrategyBinding(
                        TriggerFieldRecipientStrategyResolver.STRATEGY_TYPE,
                        List.of(MessageChannel.INBOX),
                        true,
                        Map.of(
                                "recipientType", RecipientType.CUSTOMER.name(),
                                "recipientIdField", "customerId"
                        )
                )),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "evt-payment-proof-approved",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "invoice",
                "invoice-1001",
                Map.of(
                        "nodeName", "付款回单",
                        "customerId", "5001"
                )
        ));

        assertThat(result.status()).isEqualTo(NotificationTriggerStatus.CREATED);
        assertThat(result.requestResult().request().status())
                .isEqualTo(io.saasforge.notification.domain.MessageRequestStatus.CREATED);
        assertThat(result.requestResult().request().variableSnapshot())
                .contains("付款回单")
                .doesNotContain("customerId");
        assertThat(result.requestResult().deliveries()).singleElement()
                .satisfies(delivery -> {
                    assertThat(delivery.recipientType()).isEqualTo(RecipientType.CUSTOMER);
                    assertThat(delivery.recipientId()).isEqualTo("5001");
                    assertThat(delivery.bodySnapshot()).isEqualTo("付款回单 已审核通过");
                });
    }

    @Test
    void dispatchesInboxWithActionPayloadResolvedFromTemplateAndEventVariables() throws Exception {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "invoice_paid_inbox",
                        "支付成功",
                        MessageChannel.INBOX,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        "支付成功",
                        "订单 {{orderId}} 已支付",
                        null,
                        "{\"orderId\":{\"type\":\"STRING\",\"required\":false}}",
                        "{\"actionPayload\":{\"target\":\"ORDER_DETAIL\",\"path\":\"/pkg-workflow/pages/order-detail/index?nodeKey=sample-query-results\",\"idField\":\"orderId\",\"idParam\":\"orderId\"}}"
                )).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "invoice-paid-inbox",
                "支付成功客户站内信",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "invoice",
                "invoice-1001",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        MessageRequestResult request = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "evt-invoice-paid",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "invoice",
                "invoice-1001",
                Map.of("orderId", "9001")
        )).requestResult();
        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), request.deliveries().getFirst().id()));

        InboxMessage inbox = repository.findInboxByRecipient(1L, RecipientType.CUSTOMER, "5001").getFirst();
        assertThat(inbox.bizType()).isEqualTo("invoice");
        assertThat(inbox.bizId()).isEqualTo("invoice-1001");
        assertThat(new tools.jackson.databind.json.JsonMapper().readValue(inbox.actionPayload(), new TypeReference<Map<String, String>>() {
        })).containsExactly(
                entry("target", "ORDER_DETAIL"),
                entry("path", "/pkg-workflow/pages/order-detail/index?nodeKey=sample-query-results&orderId=9001"),
                entry("idField", "orderId"),
                entry("idParam", "orderId"),
                entry("id", "9001")
        );
    }

    @Test
    void dispatchesSharedInboxWithConfiguredActionPayload() throws Exception {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX))
        );
        MessageTemplate template = MessageTemplate.draft(
                92001L,
                1L,
                null,
                "shared_invoice_paid_inbox",
                "共享支付成功通知",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "支付成功",
                "订单 {{orderId}} 已支付",
                null,
                "{\"orderId\":{\"type\":\"STRING\",\"required\":true}}",
                "{\"actionPayload\":{\"target\":\"ORDER_DETAIL\",\"path\":\"/orders/detail\",\"idField\":\"orderId\",\"idParam\":\"orderId\"}}",
                1001L,
                clock.instant()
        ).publish(
                1001L,
                clock.instant().plusSeconds(1)
        );
        repository.saveTemplate(template);
        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "invoice",
                "invoice-shared-1",
                Map.of("orderId", "9001"),
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                "manual-shared-inbox",
                0
        ));

        service.dispatchDelivery(new DispatchMessageDeliveryCommand(
                adminContext(),
                request.deliveries().getFirst().id()
        ));

        InboxMessage inbox = repository.findInboxByRecipient(1L, RecipientType.CUSTOMER, "5001").getFirst();
        assertThat(new tools.jackson.databind.json.JsonMapper().readValue(inbox.actionPayload(), new TypeReference<Map<String, String>>() {
        })).containsExactly(
                entry("target", "ORDER_DETAIL"),
                entry("path", "/orders/detail?orderId=9001"),
                entry("idField", "orderId"),
                entry("idParam", "orderId"),
                entry("id", "9001")
        );
    }

    @Test
    void dispatchesInboxWithoutFallingBackToBizIdWhenActionIdFieldIsMissing() throws Exception {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "invoice_paid_missing_action_id_inbox",
                        "支付成功",
                        MessageChannel.INBOX,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        "支付成功",
                        "订单支付成功",
                        null,
                        "{\"orderId\":{\"type\":\"STRING\",\"required\":false}}",
                        "{\"actionPayload\":{\"target\":\"ORDER_DETAIL\",\"path\":\"/pkg-workflow/pages/order-detail/index?nodeKey=sample-query-results&orderId=stale-order\",\"idField\":\"orderId\",\"idParam\":\"orderId\"}}"
                )).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "invoice-paid-missing-action-id-inbox",
                "支付成功客户站内信",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "invoice",
                "invoice-1002",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        MessageRequestResult request = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "evt-invoice-paid-missing-action-id",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "invoice",
                "invoice-1002",
                Map.of()
        )).requestResult();
        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), request.deliveries().getFirst().id()));

        InboxMessage inbox = repository.findInboxByRecipient(1L, RecipientType.CUSTOMER, "5001").getFirst();
        assertThat(new tools.jackson.databind.json.JsonMapper().readValue(inbox.actionPayload(), new TypeReference<Map<String, String>>() {
        })).containsExactly(
                entry("target", "ORDER_DETAIL"),
                entry("path", "/pkg-workflow/pages/order-detail/index?nodeKey=sample-query-results"),
                entry("idField", "orderId"),
                entry("idParam", "orderId")
        ).doesNotContainValue("invoice-1002");
    }

    @Test
    void dispatchesInboxRemovingStalePathIdWhenConfiguredIdFieldIsBlank() throws Exception {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "blank-action-id-field-inbox",
                        "通知",
                        MessageChannel.INBOX,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        "通知",
                        "通知内容",
                        null,
                        "{}",
                        "{\"actionPayload\":{\"target\":\"ORDER_DETAIL\",\"path\":\"/pkg-workflow/pages/order-detail/index?orderId=stale-order\",\"idField\":\"\",\"idParam\":\"orderId\"}}"
                )).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "blank-action-id-field-inbox",
                "客户站内信",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "invoice",
                "invoice-1003",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        MessageRequestResult request = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "evt-blank-action-id-field",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "invoice",
                "invoice-1003",
                Map.of()
        )).requestResult();
        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), request.deliveries().getFirst().id()));

        InboxMessage inbox = repository.findInboxByRecipient(1L, RecipientType.CUSTOMER, "5001").getFirst();
        assertThat(new tools.jackson.databind.json.JsonMapper().readValue(inbox.actionPayload(), new TypeReference<Map<String, String>>() {
        })).containsExactly(
                entry("target", "ORDER_DETAIL"),
                entry("path", "/pkg-workflow/pages/order-detail/index"),
                entry("idField", ""),
                entry("idParam", "orderId")
        );
    }

    @Test
    void dispatchesInboxWithoutIdWhenNoIdFieldIsConfigured() throws Exception {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "static_action_id_inbox",
                        "通知",
                        MessageChannel.INBOX,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        "通知",
                        "通知内容",
                        null,
                        "{}",
                        "{\"actionPayload\":{\"target\":\"COUPON_WALLET\",\"path\":\"/pkg-payment/pages/coupons/index\"}}"
                )).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "static-action-id-inbox",
                "优惠券客户站内信",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "coupon",
                "coupon-1001",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        MessageRequestResult request = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "evt-static-action-id",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "coupon",
                "coupon-1001",
                Map.of()
        )).requestResult();
        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), request.deliveries().getFirst().id()));

        InboxMessage inbox = repository.findInboxByRecipient(1L, RecipientType.CUSTOMER, "5001").getFirst();
        assertThat(new tools.jackson.databind.json.JsonMapper().readValue(inbox.actionPayload(), new TypeReference<Map<String, String>>() {
        })).containsExactly(
                entry("target", "COUPON_WALLET"),
                entry("path", "/pkg-payment/pages/coupons/index")
        );
    }

    @Test
    void createFromTriggerEnrichesVariablesBeforeRendering() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationContextEnricherCatalog contextCatalog = new NotificationContextEnricherCatalog(List.of(
                workflowSummaryEnricher()
        ));
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                recipientStrategyCatalog(),
                contextCatalog
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "workflow_context_summary",
                        "流程上下文通知",
                        MessageChannel.INBOX,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        "上下文通知",
                        "请处理 {{customerName}}",
                        null,
                        "{\"customerName\":{\"type\":\"string\",\"required\":true}}",
                        "{}"
                )).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow-context",
                "流程上下文通知",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                List.of(new NotificationContextEnrichmentBinding(
                        "WORKFLOW_SUMMARY",
                        "bizId",
                        List.of("customerName"),
                        Map.of()
                )),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "evt-context",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("bizId", "workflow-1")
        ));

        assertThat(result.status()).isEqualTo(NotificationTriggerStatus.CREATED);
        assertThat(result.requestResult().request().variableSnapshot())
                .contains("\"customerName\":\"Acme\"");
        assertThat(result.requestResult().deliveries()).singleElement()
                .satisfies(delivery -> assertThat(delivery.bodySnapshot()).isEqualTo("请处理 Acme"));
    }

    @Test
    void createFromTriggerPreservesRegisteredGrantActor() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "grant-trigger",
                "授权触发通知",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                grantContext(),
                "evt-grant",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC")
        ));

        assertThat(result.requestResult().request().createdByType()).isEqualTo("GRANT");
        assertThat(result.requestResult().request().createdById()).isEqualTo(2001L);
    }

    @Test
    void eventRuleStoresStrategyBindingsWithoutOldFlatRecipients() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));

        MessageEventRule rule = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "strategy-storage",
                "策略收件人通知",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(),
                fixedRecipients(RecipientType.SYS_USER, "1001", MessageChannel.INBOX),
                0
        ));

        assertThat(rule.recipientStrategy()).contains("\"strategyType\":\"FIXED_RECIPIENTS\"");
        assertThat(rule.recipientStrategy()).doesNotContain("\"recipientType\":\"CUSTOMER\"");
        assertThatThrownBy(() -> new RecipientStrategyBindingJsonCodec().parse("""
                [{"recipientType":"CUSTOMER","recipientId":"5001"}]
                """))
                .isInstanceOfSatisfying(NotificationException.class, exception ->
                        assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_RECIPIENT_STRATEGY_INVALID")
                );
    }

    @Test
    void admittedManualReplayReturnsOriginalFactsWithoutRevalidatingChangedRouting() {
        var repository = new InMemoryNotificationRepository();
        var dispatch = org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class);
        var service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)), dispatch);
        var template = service.publishTemplate(new PublishMessageTemplateCommand(adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()));
        var command = new SendManualNotificationCommand(adminContext(), MessageType.TRANSACTIONAL, "workflow_node", "workflow-1", Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)), fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX), "manual-routing-replay", 0)
                .withMqBindingCode("cluster-a");
        var first = service.sendManual(command);
        org.mockito.Mockito.clearInvocations(dispatch);
        org.mockito.Mockito.doThrow(new IllegalStateException("target now disabled")).when(dispatch).validateSelection(adminContext(), "cluster-a");
        var replay = service.sendManual(command);
        assertThat(replay.request().id()).isEqualTo(first.request().id());
        assertThat(replay.deliveries()).containsExactlyElementsOf(first.deliveries());
        org.mockito.Mockito.verifyNoInteractions(dispatch);
    }

    @Test void manualNotificationForwardsItsExplicitMqBindingAndPreservesItWhenReplacingTheIdempotencyKey() {
        var repository=new InMemoryNotificationRepository();var dispatch=org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class);
        var service=newService(repository,List.of(new RecordingChannel(MessageChannel.INBOX)),dispatch);
        var template=service.publishTemplate(new PublishMessageTemplateCommand(adminContext(),io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()));
        var command=new SendManualNotificationCommand(adminContext(),MessageType.TRANSACTIONAL,"workflow_node","workflow-1",Map.of("nodeName","KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX,template.templateCode(),true)),fixedRecipients(RecipientType.CUSTOMER,"5001",MessageChannel.INBOX),"manual-mq-target",0)
                .withMqBindingCode("cluster-a");
        var result=service.sendManual(command);
        assertThat(command.withIdempotencyKey("next-key").mqBindingCode()).isEqualTo("cluster-a");
        org.mockito.Mockito.verify(dispatch).validateSelection(adminContext(),"cluster-a");
        org.mockito.Mockito.verify(dispatch).schedule(org.mockito.ArgumentMatchers.eq(adminContext()),org.mockito.ArgumentMatchers.eq(result.deliveries().getFirst()),org.mockito.ArgumentMatchers.eq("cluster-a"));
    }

    @Test
    void manualNotificationUsesFixedRecipientsStrategy() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));

        MessageRequestResult result = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                "manual-fixed-recipients",
                0
        ));

        assertThat(result.request().recipientSnapshot()).contains("\"recipients\"");
        assertThat(result.deliveries()).hasSize(1);
    }

    @Test
    void manualNotificationStoresRequestSourceApp() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        SecurityContext secondaryAppContext = adminContext(2L);
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                secondaryAppContext, io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        secondaryAppContext, io.saasforge.metadata.MetadataScope.TENANT,
                        "app-b_workflow_node_opened",
                        "流程节点打开",
                        MessageChannel.INBOX,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        "待处理事项",
                        "请处理 {{nodeName}}",
                        null,
                        "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                        "{}"
                )).id()
        ));

        MessageRequestResult result = service.sendManual(new SendManualNotificationCommand(
                secondaryAppContext,
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                "app-b-manual-fixed-recipients",
                0
        ));

        assertThat(result.request().sourceAppId()).isEqualTo(2L);
        assertThat(repository.findRequestById(1L, 2L, result.request().id())).contains(result.request());
        assertThat(repository.findRequestById(1L, 1L, result.request().id())).isEmpty();
    }

    @Test
    void listsDeliveriesWithKeywordChannelAndStatusFilters() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        MessageRequestResult result = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                "manual-list-deliveries",
                0
        ));

        MessageDeliveryPage page = service.listDeliveries(new ListMessageDeliveriesQuery(
                adminContext(),
                template.templateCode(),
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                null,
                result.request().id(),
                1,
                20
        ));

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).extracting(item -> item.delivery().templateCode())
                .containsExactly(template.templateCode());
        assertThat(page.items()).extracting(item -> item.delivery().requestId())
                .containsExactly(result.request().id());
        assertThat(page.items()).extracting(MessageDeliveryListItem::messageType)
                .containsExactly(MessageType.TRANSACTIONAL);
    }

    @Test
    void listDeliveriesStaysInsideCurrentApp() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate saasforgeTemplate = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand("saasforge_delivery_scope")).id()
        ));
        SecurityContext secondaryAppContext = adminContext(2L);
        MessageTemplate secondaryAppTemplate = service.publishTemplate(new PublishMessageTemplateCommand(
                secondaryAppContext, io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        secondaryAppContext, io.saasforge.metadata.MetadataScope.TENANT,
                        "app-b_delivery_scope",
                        "流程节点打开",
                        MessageChannel.INBOX,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        "待处理事项",
                        "请处理 {{nodeName}}",
                        null,
                        "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                        "{}"
                )).id()
        ));
        MessageRequestResult saasforgeRequest = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX, saasforgeTemplate.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                "platform-list-delivery-scope",
                0
        ));
        service.sendManual(new SendManualNotificationCommand(
                secondaryAppContext,
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-2",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX, secondaryAppTemplate.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                "app-b-list-delivery-scope",
                0
        ));

        MessageDeliveryPage page = service.listDeliveries(new ListMessageDeliveriesQuery(
                adminContext(),
                null,
                MessageChannel.INBOX,
                null,
                null,
                null,
                1,
                20
        ));

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).extracting(item -> item.delivery().id())
                .containsExactly(saasforgeRequest.deliveries().getFirst().id());
    }

    @Test
    void getDeliveryRejectsOtherAppRequest() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        SecurityContext secondaryAppContext = adminContext(2L);
        MessageTemplate secondaryAppTemplate = service.publishTemplate(new PublishMessageTemplateCommand(
                secondaryAppContext, io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        secondaryAppContext, io.saasforge.metadata.MetadataScope.TENANT,
                        "app-b_delivery_detail_scope",
                        "流程节点打开",
                        MessageChannel.INBOX,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        "待处理事项",
                        "请处理 {{nodeName}}",
                        null,
                        "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                        "{}"
                )).id()
        ));
        MessageRequestResult secondaryAppRequest = service.sendManual(new SendManualNotificationCommand(
                secondaryAppContext,
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-2",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX, secondaryAppTemplate.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                "app-b-get-delivery-scope",
                0
        ));

        assertThatThrownBy(() -> service.getDelivery(adminContext(), secondaryAppRequest.deliveries().getFirst().id()))
                .isInstanceOfSatisfying(NotificationException.class, exception ->
                        assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_NOT_FOUND"));
    }

    @Test
    void recordReceiptRejectsOtherAppDelivery() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.EMAIL)));
        SecurityContext secondaryAppContext = adminContext(2L);
        MessageTemplate secondaryAppTemplate = service.publishTemplate(new PublishMessageTemplateCommand(
                secondaryAppContext, io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        secondaryAppContext, io.saasforge.metadata.MetadataScope.TENANT,
                        "app-b_receipt_scope",
                        "邮件通知",
                        MessageChannel.EMAIL,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        "通知",
                        "请处理 {{nodeName}}",
                        null,
                        "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                        "{}"
                )).id()
        ));
        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                secondaryAppContext,
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-2",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.EMAIL, secondaryAppTemplate.templateCode(), true)),
                fixedRecipients(RecipientType.EMAIL_ADDRESS, "ops@example.com", MessageChannel.EMAIL),
                "app-b-receipt-scope",
                0
        ));
        MessageDelivery sent = service.dispatchDelivery(new DispatchMessageDeliveryCommand(
                secondaryAppContext,
                request.deliveries().getFirst().id()
        ));

        assertThatThrownBy(() -> service.recordReceipt(new RecordMessageReceiptCommand(
                adminContext(),
                "email",
                sent.providerMessageId(),
                "DELIVERED",
                true,
                null,
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_NOT_FOUND"));
    }

    @Test
    void getsDeliveryViewWithRequestMessageType() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX))
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                "manual-delivery-view",
                0
        ));

        MessageDeliveryListItem view = service.getDeliveryView(
                adminContext(),
                request.deliveries().getFirst().id()
        );

        assertThat(view.delivery().id()).isEqualTo(request.deliveries().getFirst().id());
        assertThat(view.messageType()).isEqualTo(MessageType.TRANSACTIONAL);
    }

    @Test
    void dispatchesDeliveryViewWithRequestMessageType() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX))
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                "manual-dispatch-view",
                0
        ));

        MessageDeliveryListItem view = service.dispatchDeliveryView(new DispatchMessageDeliveryCommand(
                adminContext(),
                request.deliveries().getFirst().id()
        ));

        assertThat(view.delivery().status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(view.messageType()).isEqualTo(MessageType.TRANSACTIONAL);
    }

    @Test
    void validateEventRuleReturnsDiagnosticInsteadOfSavingRule() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));

        MessageEventRuleValidationResult result = service.validateEventRule(new ValidateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                List.of()
        , null));

        assertThat(result.valid()).isTrue();
        assertThat(result.issues()).isEmpty();
        assertThat(repository.countEventRules(1L, 1L, null, null)).isZero();
    }

    @Test
    void validateEventRuleReportsRuleValidatorFailuresAsIssues() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));

        MessageEventRuleValidationResult result = service.validateEventRule(new ValidateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, "missing-template", true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                List.of()
        , null));

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_UNAVAILABLE");
            assertThat(issue.field()).isEqualTo("templateBindings");
        });
        assertThat(repository.countEventRules(1L, 1L, null, null)).isZero();
    }

    @Test
    void selectedDispatchChecksAllRevisionsAndOwnersBeforeSendingOnlyConfirmedDeliveries() {
        var repository = org.mockito.Mockito.spy(new InMemoryNotificationRepository());
        var inbox = new RecordingChannel(MessageChannel.INBOX);
        var service = newService(repository, List.of(inbox));
        var template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), MetadataScope.TENANT, service.createTemplate(templateCommand()).id()));
        var now = Instant.parse("2026-07-09T00:00:00Z");
        var first = service.sendManual(manualInboxCommand(template, "selected", "5001")).deliveries().getFirst()
                .markFailedPermanently("CHANNEL_FAILED", "failed", null, now);
        var second = service.sendManual(manualInboxCommand(template, "other", "5002")).deliveries().getFirst()
                .markFailedPermanently("CHANNEL_FAILED", "failed", null, now);
        repository.saveDelivery(first);
        repository.saveDelivery(second);
        var selection = new DispatchSelectedDeliveriesCommand.Selection(first.id(), first.versionNo());
        var stale = new DispatchSelectedDeliveriesCommand.Selection(second.id(), second.versionNo() - 1);
        assertThatThrownBy(() -> new DispatchSelectedDeliveriesCommand(adminContext(), List.of(selection, selection)))
                .isInstanceOf(NotificationException.class);
        assertThatThrownBy(() -> new DispatchSelectedDeliveriesCommand(adminContext(), List.of()))
                .isInstanceOf(NotificationException.class);
        for (var other : List.of(adminContext(2L), adminContext(1L, 2L))) {
            assertThatThrownBy(() -> service.dispatchSelectedDeliveries(
                    new DispatchSelectedDeliveriesCommand(other, List.of(selection))))
                    .isInstanceOf(NotificationException.class);
        }
        org.mockito.Mockito.clearInvocations(repository);
        assertThatThrownBy(() -> service.dispatchSelectedDeliveries(
                new DispatchSelectedDeliveriesCommand(adminContext(), List.of(selection, stale))))
                .isInstanceOf(NotificationException.class);
        assertThat(inbox.sent).isEmpty();
        org.mockito.Mockito.verify(repository).findDeliveriesByIds(1L, 1L, List.of(first.id(), second.id()));
        org.mockito.Mockito.verifyNoMoreInteractions(repository);
        var command = new DispatchSelectedDeliveriesCommand(adminContext(), List.of(selection));
        var receipt = service.dispatchSelectedDeliveries(command);
        assertThat(receipt.items()).containsExactly(
                new SelectedDeliveryDispatchResult.Item(first.id(), SelectedDeliveryDispatchResult.Status.DISPATCHED));
        assertThatThrownBy(() -> service.dispatchSelectedDeliveries(command)).isInstanceOf(NotificationException.class);
        assertThat(inbox.sent).extracting(SendMessageCommand::deliveryId).containsExactly(first.id());
        assertThat(repository.findDeliveryById(1L, second.id())).contains(second);
    }

    @Test
    void batchDispatchAppliesSourceAppBeforeLimitAndNeverReportsAnotherAppsIds() {
        var repository = new InMemoryNotificationRepository();
        var inbox = new RecordingChannel(MessageChannel.INBOX);
        var service = newService(repository, List.of(inbox));
        var first = adminContext();
        var second = adminContext(2L);
        var now = Instant.parse("2026-07-09T00:00:00Z");
        for (var owner : List.of(first, second)) {
            var template = service.publishTemplate(new PublishMessageTemplateCommand(owner, MetadataScope.TENANT,
                    service.createTemplate(templateCommand(owner, "app-" + owner.appId() + "-inbox")).id()));
            var failed = service.sendManual(manualInboxCommand(owner, template, "app-" + owner.appId(), "5001"))
                    .deliveries().getFirst().markFailedPermanently("CHANNEL_FAILED", "failed", null, now);
            repository.saveDelivery(failed);
            if (owner == first) {
                var empty = service.batchDispatchDeliveries(new BatchDispatchMessageDeliveriesCommand(
                        second, null, null, null, null, null, 1));
                assertThat(empty.items()).isEmpty();
                assertThat(empty.requestedCount()).isZero();
                assertThat(inbox.sent).isEmpty();
            }
        }
        var result = service.batchDispatchDeliveries(new BatchDispatchMessageDeliveriesCommand(
                first, null, null, null, null, null, 1));
        assertThat(result.requestedCount()).isEqualTo(1);
        assertThat(result.dispatchedCount()).isEqualTo(1);
        var delivered = result.items().getFirst().deliveryId();
        assertThat(inbox.sent).extracting(SendMessageCommand::deliveryId).containsExactly(delivered);
        var requestId = repository.findDeliveryById(1L, delivered).orElseThrow().requestId();
        assertThat(repository.findRequestById(1L, first.appId(), requestId)).isPresent();
        assertThat(repository.findRequestById(1L, second.appId(), requestId)).isEmpty();
    }

    @Test
    void batchDispatchOnlyRetriesFailedOrRetryingDeliveries() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel inbox = new RecordingChannel(MessageChannel.INBOX);
        NotificationApplicationService service = newService(repository, List.of(inbox));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        MessageRequestResult failedRequest = service.sendManual(manualInboxCommand(template, "failed-delivery", "5001"));
        MessageRequestResult retryingRequest = service.sendManual(manualInboxCommand(template, "retrying-delivery", "5002"));
        MessageRequestResult sentRequest = service.sendManual(manualInboxCommand(template, "sent-delivery", "5003"));
        Instant now = Instant.parse("2026-07-09T00:00:00Z");
        MessageDelivery failed = failedRequest.deliveries().getFirst()
                .markFailedPermanently("CHANNEL_FAILED", "failed", null, now);
        MessageDelivery retrying = retryingRequest.deliveries().getFirst()
                .markSending(now)
                .markFailed("CHANNEL_TIMEOUT", "timeout", now.plusSeconds(60), now);
        MessageDelivery sent = sentRequest.deliveries().getFirst()
                .markSending(now)
                .markSent("local", null, "provider-sent", "ACCEPTED", now);
        repository.saveDelivery(failed);
        repository.saveDelivery(retrying);
        repository.saveDelivery(sent);

        BatchDispatchMessageDeliveriesResult result = service.batchDispatchDeliveries(
                new BatchDispatchMessageDeliveriesCommand(
                        adminContext(),
                        null,
                        MessageChannel.INBOX,
                        template.templateCode(),
                        null,
                        null,
                        20
                )
        );

        assertThat(result.requestedCount()).isEqualTo(2);
        assertThat(result.dispatchedCount()).isEqualTo(2);
        assertThat(result.skippedCount()).isZero();
        assertThat(inbox.sent).hasSize(2);
        assertThat(inbox.sent).extracting(SendMessageCommand::deliveryId)
                .containsExactlyInAnyOrder(failed.id(), retrying.id());
        assertThat(repository.findDeliveryById(1L, sent.id())).get()
                .extracting(MessageDelivery::status)
                .isEqualTo(MessageDeliveryStatus.SENT);
    }

    @Test
    void batchDispatchSkipsDeliveryWhenFailureClaimIsLost() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository() {
            @Override
            public boolean compareAndSetDelivery(Long appId, Long version, MessageDelivery next) {
                return false;
            }
        };
        RecordingChannel inbox = new RecordingChannel(MessageChannel.INBOX);
        NotificationApplicationService service = newService(repository, List.of(inbox));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand("claim-lost")).id()
        ));
        MessageRequestResult request = service.sendManual(manualInboxCommand(template, "claim-lost", "5001"));
        Instant now = Instant.parse("2026-07-09T00:00:00Z");
        MessageDelivery failed = request.deliveries().getFirst()
                .markFailedPermanently("CHANNEL_FAILED", "failed", null, now);
        repository.saveDelivery(failed);

        BatchDispatchMessageDeliveriesResult result = service.batchDispatchDeliveries(
                new BatchDispatchMessageDeliveriesCommand(
                        adminContext(),
                        MessageDeliveryStatus.FAILED,
                        MessageChannel.INBOX,
                        template.templateCode(),
                        null,
                        null,
                        20
                )
        );

        assertThat(result.requestedCount()).isEqualTo(1);
        assertThat(result.dispatchedCount()).isZero();
        assertThat(result.skippedCount()).isEqualTo(1);
        assertThat(inbox.sent).isEmpty();
        assertThat(result.items().getFirst().status()).isEqualTo("SKIPPED");
    }

    @Test
    void manualNotificationValidatesRecipientStrategyConfigBeforeCreatingRequest() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.EMAIL)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(emailTemplateCommand("manual-invalid-strategy")).id()
        ));
        List<RecipientStrategyBinding> invalidStrategies = List.of(new RecipientStrategyBinding(
                "FIXED_RECIPIENTS",
                List.of(MessageChannel.EMAIL),
                true,
                Map.of("recipients", List.of(Map.of(
                        "recipientType", RecipientType.EMAIL_ADDRESS.name(),
                        "recipientId", "partner@example.com",
                        "email", "partner@example.com",
                        "channels", List.of(MessageChannel.EMAIL.name())
                )))
        ));

        assertThatThrownBy(() -> service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.EMAIL, template.templateCode(), true)),
                invalidStrategies,
                "manual-invalid-strategy",
                0
        )))
                .isInstanceOfSatisfying(NotificationException.class, exception ->
                        assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_RECIPIENT_STRATEGY_CONFIG_INVALID")
                );
    }

    @Test
    void createsDeliveriesOnlyForEligibleChannels() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(
                new RecordingChannel(MessageChannel.EMAIL),
                new RecordingChannel(MessageChannel.SMS)
        ));
        MessageTemplate email = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(emailTemplateCommand("eligible-email")).id()
        ));
        MessageTemplate sms = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(smsTemplateCommand("eligible-sms")).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "eligible-channels",
                "渠道匹配通知",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(
                        new TemplateBinding(MessageChannel.EMAIL, email.templateCode(), true),
                        new TemplateBinding(MessageChannel.SMS, sms.templateCode(), true)
                ),
                fixedRecipients(RecipientType.EMAIL_ADDRESS, EMAIL_HASH, EMAIL_HASH, "a***@example.com", MessageChannel.EMAIL),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "eligible-channels-event",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC")
        ));

        assertThat(result.requestResult().deliveries())
                .extracting(delivery -> delivery.channel())
                .containsExactly(MessageChannel.EMAIL);
    }

    @Test
    void createFromTriggerKeepsSmsDeliveryWhenEmailInlineImageCannotBeResolved() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.EMAIL), new RecordingChannel(MessageChannel.SMS)),
                new FailingAttachmentFilePort()
        );
        MessageTemplate email = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "channel-review-passed-email",
                        "渠道审核通过邮件",
                        MessageChannel.EMAIL,
                        MessageType.TRANSACTIONAL,
                        MessageContentFormat.HTML,
                        "zh-HK",
                        1,
                        "您的合作申请已通过审核",
                        "<p>流程节点 {{nodeName}}</p>",
                        null,
                        "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                        "{\"email\":{\"signature\":{\"mode\":\"NONE\"},\"inlineImages\":[{\"cid\":\"platform-logo\",\"fileCode\":\"SAASFORGE_EMAIL_LOGO_GREEN\"}]}}"
                )).id()
        ));
        MessageTemplate sms = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "channel-review-passed-sms",
                        "渠道审核通过短信",
                        MessageChannel.SMS,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        null,
                        "您的渠道申请已通过{{nodeName}}审核。",
                        "SMS_511275274",
                        "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                        "{\"providerSendMode\":\"TEMPLATE_CODE\",\"signName\":\"利柏思商务\",\"providerParameterKeys\":[\"nodeName\"]}"
                )).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "channel-review-passed",
                "渠道审核通过通知",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "channel_onboarding_application",
                "1001",
                List.of(
                        new TemplateBinding(MessageChannel.EMAIL, email.templateCode(), true),
                        new TemplateBinding(MessageChannel.SMS, sms.templateCode(), true)
                ),
                List.of(new RecipientStrategyBinding(
                        "FIXED_RECIPIENTS",
                        List.of(MessageChannel.EMAIL, MessageChannel.SMS),
                        true,
                        Map.of("recipients", List.of(
                                Map.of(
                                        "recipientType", RecipientType.EMAIL_ADDRESS.name(),
                                        "recipientId", "partner@example.com",
                                        "addressHash", EMAIL_HASH,
                                        "addressMask", "p***@example.com",
                                        "channels", List.of(MessageChannel.EMAIL.name())
                                ),
                                Map.of(
                                        "recipientType", RecipientType.PHONE_NUMBER.name(),
                                        "recipientId", "+85251234567",
                                        "addressHash", PHONE_HASH,
                                        "addressMask", "852****4567",
                                        "channels", List.of(MessageChannel.SMS.name())
                                )
                        ))
                )),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "channel-review-passed-event",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "channel_onboarding_application",
                "1001",
                Map.of("nodeName", "KYC")
        ));

        assertThat(result.status()).isEqualTo(NotificationTriggerStatus.CREATED);
        assertThat(result.requestResult().deliveries())
                .anySatisfy(delivery -> {
                    assertThat(delivery.channel()).isEqualTo(MessageChannel.EMAIL);
                    assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.FAILED);
                })
                .anySatisfy(delivery -> {
                    assertThat(delivery.channel()).isEqualTo(MessageChannel.SMS);
                    assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.PENDING);
                });
        assertThat(result.requestResult().deliveries())
                .filteredOn(delivery -> delivery.channel() == MessageChannel.EMAIL)
                .singleElement()
                .satisfies(delivery ->
                        assertThat(delivery.providerErrorCode()).isEqualTo("EMAIL_INLINE_IMAGE_FORBIDDEN")
                );
        assertThat(repository.deliveryCount()).isEqualTo(2);
    }

    @Test
    void dispatchesParameterlessSmsTemplateWithoutVariablesWhenEventAlsoFeedsEmail() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel email = new RecordingChannel(MessageChannel.EMAIL);
        RecordingChannel sms = new RecordingChannel(MessageChannel.SMS);
        NotificationApplicationService service = newService(repository, List.of(email, sms));
        MessageTemplate emailTemplate = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(emailTemplateCommand("customer-sign-email")).id()
        ));
        MessageTemplate smsTemplate = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "partner_channel_onboarding_review_passed_sms",
                        "外部成员审核通过短信",
                        MessageChannel.SMS,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        null,
                        "您的合作申请已通过审核，电子合作协议已发送至预留邮箱，需尽快完成签署。如非本人操作，请忽略。",
                        "SMS_511160205",
                        "{}",
                        "{\"providerSendMode\":\"TEMPLATE_CODE\",\"signName\":\"利柏思商务\",\"providerParameterKeys\":[]}"
                )).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "customer-sign-requested",
                "客户待签署通知",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(
                        new TemplateBinding(MessageChannel.EMAIL, emailTemplate.templateCode(), true),
                        new TemplateBinding(MessageChannel.SMS, smsTemplate.templateCode(), true)
                ),
                List.of(
                        fixedRecipients(
                                RecipientType.EMAIL_ADDRESS,
                                EMAIL_HASH,
                                EMAIL_HASH,
                                "a***@example.com",
                                MessageChannel.EMAIL
                        ).getFirst(),
                        fixedRecipients(
                                RecipientType.PHONE_NUMBER,
                                null,
                                PHONE_HASH,
                                "852****1234",
                                MessageChannel.SMS
                        ).getFirst()
                ),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "customer-sign-requested-event",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "待客户签署")
        ));
        MessageDelivery smsDelivery = result.requestResult().deliveries()
                .stream()
                .filter(delivery -> delivery.channel() == MessageChannel.SMS)
                .findFirst()
                .orElseThrow();

        MessageDelivery dispatched = service.dispatchDelivery(new DispatchMessageDeliveryCommand(
                adminContext(),
                smsDelivery.id()
        ));

        assertThat(dispatched.status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(sms.sent).singleElement()
                .satisfies(command -> {
                    assertThat(command.providerTemplateId()).isEqualTo("SMS_511160205");
                    assertThat(command.variables()).isEmpty();
                });
    }

    @Test
    void fixedExternalRecipientAuthorizesDirectAddressDelivery() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel email = new RecordingChannel(MessageChannel.EMAIL);
        NotificationApplicationService service = newService(repository, List.of(email));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(emailTemplateCommand("fixed-direct-email")).id()
        ));

        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.EMAIL, template.templateCode(), true)),
                fixedRecipients(RecipientType.EMAIL_ADDRESS, "partner@example.com", MessageChannel.EMAIL),
                "manual-fixed-direct-email",
                0
        ));

        assertThat(request.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.recipientAddressDirectAllowed()).isTrue();
            assertThat(delivery.recipientId()).isEqualTo("partner@example.com");
        });

        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), request.deliveries().getFirst().id()));

        assertThat(email.sent).singleElement()
                .extracting(SendMessageCommand::directRecipientAddressAllowed)
                .isEqualTo(true);
    }

    @Test
    void emailDeliveryStoresResolvedSignatureAttachmentSnapshotAndAccountId() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        repository.saveChannelAccount(emailAccount("""
                {"defaultSignature":{"textTemplate":"Support {{senderName}}","htmlTemplate":"<p>Support {{senderName}}</p>"}}
                """));
        RecordingChannel email = new RecordingChannel(MessageChannel.EMAIL, "email", "email");
        RecordingAttachmentFilePort filePort = new RecordingAttachmentFilePort();
        filePort.descriptors.put(
                "FILE_GUIDE",
                new EmailAttachmentDescriptor("FILE_GUIDE", "guide.pdf", "application/pdf", 128L, "sha-guide")
        );
        NotificationApplicationService service = newService(repository, List.of(email), filePort);
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "email-default-signature",
                        "邮件默认签名",
                        MessageChannel.EMAIL,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        "通知 {{nodeName}}",
                        "请处理 {{nodeName}}",
                        null,
                        "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                        """
                                {
                                  "email": {
                                    "signature": {"mode":"ACCOUNT_DEFAULT"},
                                    "attachments": [
                                      {"source":"STATIC_FILE","fileCode":"FILE_GUIDE","required":true}
                                    ]
                                  }
                                }
                                """
                )).id()
        ));

        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.EMAIL, template.templateCode(), true)),
                fixedRecipients(RecipientType.EMAIL_ADDRESS, "partner@example.com", MessageChannel.EMAIL),
                "manual-email-default-signature",
                0
        ));

        MessageDelivery delivery = request.deliveries().getFirst();
        assertThat(delivery.bodySnapshot()).isEqualTo("请处理 KYC\n\nSupport Platform Console");
        assertThat(delivery.channelAccountId()).isEqualTo(9101L);
        assertThat(delivery.channelPayloadSnapshot()).contains("\"FILE_GUIDE\"");

        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), delivery.id()));

        assertThat(email.sent).singleElement().satisfies(command -> {
            assertThat(command.accountId()).isEqualTo(9101L);
            assertThat(command.emailOptions()).isNotNull();
            assertThat(command.emailOptions().contentType()).isEqualTo(io.saasforge.notification.application.email.EmailContentType.TEXT);
            assertThat(command.emailOptions().attachments()).singleElement().satisfies(attachment -> {
                assertThat(attachment.fileCode()).isEqualTo("FILE_GUIDE");
                assertThat(attachment.filename()).isEqualTo("guide.pdf");
                assertThat(attachment.bizType()).isEqualTo("message_template");
                assertThat(attachment.bizId()).isEqualTo(String.valueOf(template.id()));
                assertThat(attachment.bizRole()).isEqualTo("email_attachment");
            });
        });
    }

    @Test
    void dingtalkDeliveryStoresResolvedGroupAccountSnapshot() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        repository.saveChannelAccount(dingTalkAccount(
                9301L,
                "ops-alerts",
                "运营提醒群",
                MessageChannelAccountStatus.ENABLED
        ));
        RecordingChannel dingtalk = new RecordingChannel(MessageChannel.DINGTALK, "dingtalk-robot", "ops-alerts");
        NotificationApplicationService service = newService(repository, List.of(dingtalk));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(dingTalkTemplateCommand("payment_succeeded_dingtalk")).id()
        ));

        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.OPERATIONS,
                "payment",
                "payment-1",
                Map.of("paymentNo", "PAY-1"),
                List.of(new TemplateBinding(MessageChannel.DINGTALK, template.templateCode(), true)),
                fixedRecipients(RecipientType.DINGTALK_GROUP, "ops-alerts", MessageChannel.DINGTALK),
                "manual-dingtalk-1",
                0
        ));

        MessageDelivery delivery = request.deliveries().getFirst();
        assertThat(delivery.channelAccountId()).isEqualTo(9301L);
        assertThat(delivery.channelPayloadSnapshot()).contains("ops-alerts", "运营提醒群", "运营机器人");
        assertThat(delivery.channelPayloadSnapshot()).doesNotContain("secret://");

        MessageDelivery sent = service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), delivery.id()));

        assertThat(sent.providerCode()).isEqualTo("ops-alerts");
        assertThat(dingtalk.sent).singleElement().satisfies(command -> {
            assertThat(command.accountId()).isEqualTo(9301L);
            assertThat(command.recipientType()).isEqualTo(RecipientType.DINGTALK_GROUP);
            assertThat(command.recipientId()).isEqualTo("ops-alerts");
        });
    }

    @Test
    void dingtalkDeliveryRejectsAccountIdWithoutMatchingProviderCode() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        repository.saveChannelAccount(dingTalkAccount(
                9301L,
                "dingding-report",
                "回单提醒群",
                MessageChannelAccountStatus.ENABLED
        ));
        RecordingChannel dingtalk = new RecordingChannel(MessageChannel.DINGTALK, "dingtalk-robot", "dingding-report");
        NotificationApplicationService service = newService(repository, List.of(dingtalk));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(dingTalkTemplateCommand("payment_proof_submitted_dingtalk")).id()
        ));

        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.OPERATIONS,
                "payment",
                "payment-1",
                Map.of("paymentNo", "PAY-1"),
                List.of(new TemplateBinding(MessageChannel.DINGTALK, template.templateCode(), true)),
                fixedRecipients(RecipientType.DINGTALK_GROUP, "9301", MessageChannel.DINGTALK),
                "manual-dingtalk-legacy-account-id",
                0
        ));

        MessageDelivery delivery = request.deliveries().getFirst();
        assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.FAILED);
        assertThat(delivery.recipientId()).isEqualTo("9301");
        assertThat(delivery.channelAccountId()).isNull();
        assertThat(delivery.providerErrorCode()).isEqualTo("DINGTALK_GROUP_ACCOUNT_NOT_FOUND");
        assertThat(dingtalk.sent).isEmpty();
    }

    @Test
    void numericDingtalkProviderCodeResolvesWithinEachAppAndTenant() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel dingtalk = new RecordingChannel(MessageChannel.DINGTALK, "dingtalk-robot", "9301");
        NotificationApplicationService service = newService(repository, List.of(dingtalk));
        long accountId = 9401L;
        for (Long appId : List.of(1L, 2L)) {
            for (Long tenantId : List.of(1L, 2L)) {
                SecurityContext context = adminContext(appId, tenantId);
                repository.saveChannelAccount(dingTalkAccount(
                        accountId, context, "9301", "Scoped group", MessageChannelAccountStatus.ENABLED));
                MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                        context, MetadataScope.TENANT,
                        service.createTemplate(dingTalkTemplateCommand(context, "numeric_group")).id()));

                MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                        context, MessageType.OPERATIONS, "payment", "payment-1", Map.of("paymentNo", "PAY-1"),
                        List.of(new TemplateBinding(MessageChannel.DINGTALK, template.templateCode(), true)),
                        fixedRecipients(RecipientType.DINGTALK_GROUP, "9301", MessageChannel.DINGTALK),
                        "numeric-group-" + appId + "-" + tenantId, 0));

                MessageDelivery delivery = request.deliveries().getFirst();
                assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.PENDING);
                assertThat(delivery.channelAccountId()).isEqualTo(accountId);
                service.dispatchDelivery(new DispatchMessageDeliveryCommand(context, delivery.id()));
                assertThat(dingtalk.sent.getLast().accountId()).isEqualTo(accountId);
                assertThat(dingtalk.sent.getLast().recipientId()).isEqualTo("9301");
                accountId++;
            }
        }
        assertThat(dingtalk.sent).hasSize(4);
    }

    @Test
    void dingtalkProviderCodeDoesNotResolveAnAccountInAnotherAppOrTenant() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        repository.saveChannelAccount(dingTalkAccount(
                9401L, adminContext(2L, 1L), "9301", "Other App", MessageChannelAccountStatus.ENABLED));
        repository.saveChannelAccount(dingTalkAccount(
                9402L, adminContext(1L, 2L), "9301", "Other Tenant", MessageChannelAccountStatus.ENABLED));
        RecordingChannel dingtalk = new RecordingChannel(MessageChannel.DINGTALK);
        NotificationApplicationService service = newService(repository, List.of(dingtalk));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), MetadataScope.TENANT,
                service.createTemplate(dingTalkTemplateCommand("isolated_group")).id()));

        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(), MessageType.OPERATIONS, "payment", "payment-1", Map.of("paymentNo", "PAY-1"),
                List.of(new TemplateBinding(MessageChannel.DINGTALK, template.templateCode(), true)),
                fixedRecipients(RecipientType.DINGTALK_GROUP, "9301", MessageChannel.DINGTALK),
                "isolated-group", 0));

        assertThat(request.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.FAILED);
            assertThat(delivery.channelAccountId()).isNull();
            assertThat(delivery.providerErrorCode()).isEqualTo("DINGTALK_GROUP_ACCOUNT_NOT_FOUND");
        });
        assertThat(dingtalk.sent).isEmpty();
    }

    @Test
    void dingtalkDeliveryFailsWhenGroupAccountIsMissing() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.DINGTALK))
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(dingTalkTemplateCommand("missing_dingtalk_group")).id()
        ));

        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.OPERATIONS,
                "payment",
                "payment-1",
                Map.of("paymentNo", "PAY-1"),
                List.of(new TemplateBinding(MessageChannel.DINGTALK, template.templateCode(), true)),
                fixedRecipients(RecipientType.DINGTALK_GROUP, "missing-alerts", MessageChannel.DINGTALK),
                "manual-dingtalk-missing",
                0
        ));

        assertThat(request.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.FAILED);
            assertThat(delivery.providerErrorCode()).isEqualTo("DINGTALK_GROUP_ACCOUNT_NOT_FOUND");
        });
    }

    @Test
    void permanentSendFailureMarksDeliveryFailedWithoutRetry() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        SendMessageResult permanentFailure = new SendMessageResult(
                false,
                null,
                "REJECTED",
                "EMAIL_ATTACHMENT_CONTENT_CHANGED",
                "email attachment changed before send",
                null,
                SendFailureDisposition.PERMANENT
        );
        RecordingChannel email = new RecordingChannel(MessageChannel.EMAIL, permanentFailure);
        NotificationApplicationService service = newService(repository, List.of(email));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(emailTemplateCommand("permanent-email-send-failure")).id()
        ));
        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.EMAIL, template.templateCode(), true)),
                fixedRecipients(RecipientType.EMAIL_ADDRESS, "partner@example.com", MessageChannel.EMAIL),
                "manual-permanent-email-send-failure",
                0
        ));

        MessageDelivery dispatched = service.dispatchDelivery(new DispatchMessageDeliveryCommand(
                adminContext(),
                request.deliveries().getFirst().id()
        ));

        assertThat(dispatched.status()).isEqualTo(MessageDeliveryStatus.FAILED);
        assertThat(dispatched.attempts()).isEqualTo(1);
        assertThat(dispatched.nextRetryAt()).isNull();
        assertThat(dispatched.providerErrorCode()).isEqualTo("EMAIL_ATTACHMENT_CONTENT_CHANGED");
    }

    @Test
    void fixedRecipientsSkipCurrentlyUnavailableTemplateChannels() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.EMAIL)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(emailTemplateCommand("fixed-partial-email")).id()
        ));
        Map<String, Object> emailRecipient = Map.of(
                "recipientType", RecipientType.EMAIL_ADDRESS.name(),
                "recipientId", "partner@example.com",
                "channels", List.of(MessageChannel.EMAIL.name())
        );
        Map<String, Object> smsRecipient = Map.of(
                "recipientType", RecipientType.PHONE_NUMBER.name(),
                "recipientId", "+85251234567",
                "channels", List.of(MessageChannel.SMS.name())
        );
        List<RecipientStrategyBinding> strategies = List.of(new RecipientStrategyBinding(
                "FIXED_RECIPIENTS",
                List.of(MessageChannel.EMAIL, MessageChannel.SMS),
                true,
                Map.of("recipients", List.of(emailRecipient, smsRecipient))
        ));

        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.EMAIL, template.templateCode(), true)),
                strategies,
                "manual-fixed-partial-email",
                0
        ));

        assertThat(request.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.channel()).isEqualTo(MessageChannel.EMAIL);
            assertThat(delivery.recipientId()).isEqualTo("partner@example.com");
        });
    }

    @Test
    void requiredDynamicStrategyFailureCreatesFailedRequestWithoutDeliveries() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageRecipientStrategyCatalog catalog = new MessageRecipientStrategyCatalog(List.of(
                new FixedRecipientsStrategyResolver(),
                failingRequiredStrategyResolver()
        ));
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                catalog
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "required-dynamic-failure",
                "必填动态策略失败",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                List.of(new RecipientStrategyBinding("FAILING_REQUIRED", List.of(MessageChannel.INBOX), true, Map.of())),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "required-dynamic-failure-event",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC")
        ));

        assertThat(result.requestResult().request().status()).isEqualTo(io.saasforge.notification.domain.MessageRequestStatus.FAILED);
        assertThat(result.requestResult().deliveries()).isEmpty();
        assertThat(result.requestResult().request().recipientSnapshot()).contains("\"status\":\"FAILED\"");
    }

    @Test
    void requiredEmptyStrategyFailsWholeRequestWhenAnotherStrategyResolves() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageRecipientStrategyCatalog catalog = new MessageRecipientStrategyCatalog(List.of(
                new FixedRecipientsStrategyResolver(),
                emptyRequiredStrategyResolver()
        ));
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                catalog
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "required-empty",
                "必填空策略",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                List.of(
                        new RecipientStrategyBinding("EMPTY_REQUIRED", List.of(MessageChannel.INBOX), true, Map.of()),
                        fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX).getFirst()
                ),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "required-empty-event",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC")
        ));

        assertThat(result.requestResult().request().status())
                .isEqualTo(io.saasforge.notification.domain.MessageRequestStatus.FAILED);
        assertThat(result.requestResult().deliveries()).isEmpty();
        assertThat(repository.deliveryCount()).isZero();
    }

    @Test
    void requiredSkippedStrategyFailsWholeRequestWhenAnotherStrategyResolves() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "required-skipped",
                "必填跳过策略",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                List.of(
                        fixedRecipients(RecipientType.EMAIL_ADDRESS, EMAIL_HASH, EMAIL_HASH, "masked-address", MessageChannel.EMAIL)
                                .getFirst(),
                        fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX).getFirst()
                ),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "required-skipped-event",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC")
        ));

        assertThat(result.requestResult().request().status())
                .isEqualTo(io.saasforge.notification.domain.MessageRequestStatus.FAILED);
        assertThat(result.requestResult().deliveries()).isEmpty();
        assertThat(repository.deliveryCount()).isZero();
    }

    @Test
    void requiredStrategyWithoutEligibleChannelFailsWholeRequestWhenAnotherStrategyResolves() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageRecipientStrategyCatalog catalog = new MessageRecipientStrategyCatalog(List.of(
                new FixedRecipientsStrategyResolver(),
                ineligibleRequiredStrategyResolver()
        ));
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                catalog
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "required-ineligible",
                "必填不可达策略",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                List.of(
                        new RecipientStrategyBinding("INELIGIBLE_REQUIRED", List.of(MessageChannel.INBOX), true, Map.of()),
                        fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX).getFirst()
                ),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "required-ineligible-event",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC")
        ));

        assertThat(result.requestResult().request().status())
                .isEqualTo(io.saasforge.notification.domain.MessageRequestStatus.FAILED);
        assertThat(result.requestResult().deliveries()).isEmpty();
        assertThat(repository.deliveryCount()).isZero();
    }

    @Test
    void manualNotificationFiltersSensitiveUndeclaredVariablesBeforeSnapshot() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));

        MessageRequestResult result = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC", "email", "opaque-contact-reference"),
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                "manual-sensitive-variable",
                0
        ));

        assertThat(result.request().variableSnapshot())
                .contains("nodeName")
                .doesNotContain("email", "opaque-contact-reference");
    }

    @Test
    void rechecksUnconfiguredTriggerWithoutRequestOrAsyncDispatch() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        AtomicLong scheduledDeliveries = new AtomicLong();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                (context, delivery) -> scheduledDeliveries.incrementAndGet()
        );
        CreateNotificationFromTriggerCommand command = new CreateNotificationFromTriggerCommand(
                adminContext(),
                "evt-unconfigured",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC")
        );

        NotificationTriggerResult first = service.createFromTrigger(command);
        NotificationTriggerResult second = service.createFromTrigger(command);

        assertThat(first.status()).isEqualTo(NotificationTriggerStatus.NO_MATCH);
        assertThat(first.requestResult()).isNull();
        assertThat(second.status()).isEqualTo(NotificationTriggerStatus.NO_MATCH);
        assertThat(repository.enabledRuleLookupCount()).isEqualTo(2);
        assertThat(repository.requestCount()).isZero();
        assertThat(repository.deliveryCount()).isZero();
        assertThat(scheduledDeliveries).hasValue(0L);
    }

    @Test
    void returnsNoMatchWhenPublishedRulesAreFilteredOutWithoutSideEffects() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        AtomicLong scheduledDeliveries = new AtomicLong();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                (context, delivery) -> scheduledDeliveries.incrementAndGet()
        );
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow-node-filtered",
                "流程节点过滤通知",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-expected",
                List.of(),
                List.of(),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "evt-filtered",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-other",
                Map.of("nodeName", "KYC")
        ));

        assertThat(result.status()).isEqualTo(NotificationTriggerStatus.NO_MATCH);
        assertThat(repository.requestCount()).isZero();
        assertThat(repository.deliveryCount()).isZero();
        assertThat(scheduledDeliveries).hasValue(0L);
    }

    @Test
    void usesHighestPriorityMatchingRule() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTriggerKey triggerKey = MessageTriggerKey.event("workflow.node-opened", 1);
        for (String template : List.of("low-template", "high-template")) service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), MetadataScope.TENANT, service.createTemplate(templateCommand(template)).id()));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service,
                new CreateMessageEventRuleCommand(adminContext(),MetadataScope.TENANT,"low-priority","Low",triggerKey,"workflow_node","workflow-1",
                        List.of(new TemplateBinding(MessageChannel.INBOX,"low-template",true)),fixedRecipients(RecipientType.CUSTOMER,"5001",MessageChannel.INBOX),List.of(),1,0,null));
        MessageEventRule highPriority = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service,
                new CreateMessageEventRuleCommand(adminContext(),MetadataScope.TENANT,"high-priority","High",triggerKey,"workflow_node","workflow-1",
                        List.of(new TemplateBinding(MessageChannel.INBOX,"high-template",true)),fixedRecipients(RecipientType.CUSTOMER,"5002",MessageChannel.INBOX),List.of(),10,0,null));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "evt-priority",
                triggerKey,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC")
        ));

        assertThat(result.status()).isEqualTo(NotificationTriggerStatus.CREATED);
        assertThat(result.requestResult().request().ruleId()).isEqualTo(highPriority.id());
        assertThat(result.requestResult().deliveries()).singleElement()
                .extracting("recipientId")
                .isEqualTo("5002");
    }

    @Test
    void replayingTriggerReturnsExistingRequestAsDuplicate() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow-node-idempotent",
                "流程节点幂等通知",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));
        CreateNotificationFromTriggerCommand command = new CreateNotificationFromTriggerCommand(
                adminContext(),
                "trigger-100",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC")
        );
        NotificationTriggerResult created = service.createFromTrigger(command);
        NotificationTriggerResult duplicate = service.createFromTrigger(command);

        assertThat(created.status()).isEqualTo(NotificationTriggerStatus.CREATED);
        assertThat(duplicate.status()).isEqualTo(NotificationTriggerStatus.DUPLICATE);
        assertThat(duplicate.requestResult()).isEqualTo(created.requestResult());
        assertThat(repository.requestCount()).isEqualTo(1);
        assertThat(repository.deliveryCount()).isEqualTo(1);
        assertThat(repository.findRequestByIdempotencyKey(1L, 1L, "workflow.node-opened:trigger-100")).isPresent();
    }

    @Test
    void eventTriggerCanUseExplicitIdempotencyKeyWhenEventIdDiffers() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        MessageTriggerKey triggerKey = MessageTriggerKey.event("partner.channel-onboarding.sign-rejected", 1);
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "channel-sign-rejected",
                "外部成员签署拒绝通知",
                triggerKey,
                "channel_onboarding_application",
                "7001",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));
        Map<String, String> variables = Map.of("nodeName", "签署拒绝");
        String idempotencyKey = "partner.channel-onboarding.sign-rejected:channel_onboarding_application:7001";

        NotificationTriggerResult created = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "callback-event-1",
                triggerKey,
                "channel_onboarding_application",
                "7001",
                variables,
                idempotencyKey
        ));
        NotificationTriggerResult duplicate = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "callback-event-2",
                triggerKey,
                "channel_onboarding_application",
                "7001",
                variables,
                idempotencyKey
        ));

        assertThat(created.status()).isEqualTo(NotificationTriggerStatus.CREATED);
        assertThat(duplicate.status()).isEqualTo(NotificationTriggerStatus.DUPLICATE);
        assertThat(repository.requestCount()).isEqualTo(1);
        assertThat(repository.deliveryCount()).isEqualTo(1);
        assertThat(repository.findRequestByIdempotencyKey(1L, 1L, idempotencyKey)).isPresent();
    }

    @Test
    void triggerFiltersVariablesByBoundTemplateSchemasBeforeRenderingAndSnapshotting() throws Exception {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow-node-filtered",
                "流程节点变量过滤通知",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        NotificationTriggerResult result = service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "trigger-filtered",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC", "phone", "opaque-phone-reference", "paymentId", "pay-100")
        ));

        assertThat(new tools.jackson.databind.json.JsonMapper().readValue(
                result.requestResult().request().variableSnapshot(),
                new TypeReference<Map<String, String>>() {
                }
        )).containsExactly(entry("nodeName", "KYC"));
        assertThat(result.requestResult().deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.bodySnapshot()).isEqualTo("请处理 KYC");
            assertThat(delivery.bodySnapshot()).doesNotContain("opaque-phone-reference", "pay-100");
        });
    }

    @Test
    void triggerRejectsMissingRequiredTemplateVariable() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow-node-required",
                "流程节点必填变量通知",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        assertThatThrownBy(() -> service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                "trigger-required-missing",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("phone", "opaque-phone-reference")
        )))
                .isInstanceOfSatisfying(NotificationException.class, exception -> {
                    assertThat(exception.errorType()).isEqualTo(ErrorType.BAD_REQUEST);
                    assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_VARIABLE_MISSING");
                });
        assertThat(repository.requestCount()).isZero();
    }

    @Test
    void triggerCommandCopiesOnlySafeStringVariables() {
        Map<String, String> variables = new LinkedHashMap<>();
        variables.put("nodeName", "KYC");
        CreateNotificationFromTriggerCommand command = new CreateNotificationFromTriggerCommand(
                adminContext(),
                "trigger-safe-variables",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                variables
        );
        variables.put("unexpected", "value");

        assertThat(command.variables()).containsExactly(entry("nodeName", "KYC"));
        assertThatThrownBy(() -> command.variables().put("other", "value"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new CreateNotificationFromTriggerCommand(
                adminContext(),
                "trigger-unsafe-variables",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                unsafeVariables("attempts", 3)
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void publishedRulesAreVisibleOnTheNextCatalogRead() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationRuleCatalog ruleCatalog = new NotificationRuleCatalog(repository);
        NotificationApplicationService service = newService(
                repository,
                ruleCatalog,
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class)
        );
        MessageTriggerKey triggerKey = MessageTriggerKey.event("workflow.node-opened", 1);
        assertThat(ruleCatalog.find(1L, 1L, triggerKey)).isEmpty();

        MessageEventRule saved = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, emptyRuleCommand("immediate-rule"));

        assertThat(ruleCatalog.find(1L, 1L, triggerKey)).containsExactly(saved);
        assertThat(repository.enabledRuleLookupCount()).isEqualTo(2);
    }

    @Test
    void failedRuleSaveDoesNotAppearInTheAuthoritativeCatalog() {
        FailingRuleSaveRepository repository = new FailingRuleSaveRepository();
        NotificationRuleCatalog ruleCatalog = new NotificationRuleCatalog(repository);
        NotificationApplicationService service = newService(
                repository,
                ruleCatalog,
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class)
        );
        MessageTriggerKey triggerKey = MessageTriggerKey.event("workflow.node-opened", 1);
        assertThat(ruleCatalog.find(1L, 1L, triggerKey)).isEmpty();

        assertThatThrownBy(() -> io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, emptyRuleCommand("failed-rule")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("database unavailable");

        assertThat(ruleCatalog.find(1L, 1L, triggerKey)).isEmpty();
        assertThat(repository.enabledRuleLookupCount()).isEqualTo(2);
    }

    @Test
    void suppressesDuplicateByTemplateRecipientRateLimit() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.SMS)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "payment_reminder_sms",
                        "付款提醒短信",
                        MessageChannel.SMS,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        null,
                        "请查看付款提醒",
                        "sms-provider-template",
                        "{}",
                        "{}"
                )).id()
        ));

        SendManualNotificationCommand command = new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "bill",
                "bill-1",
                Map.of(),
                List.of(new TemplateBinding(MessageChannel.SMS, template.templateCode(), true)),
                fixedRecipients(RecipientType.PHONE_NUMBER, null, PHONE_HASH, "852****1234", MessageChannel.SMS),
                "manual-1",
                1
        );

        MessageRequestResult first = service.sendManual(command);
        MessageRequestResult second = service.sendManual(command.withIdempotencyKey("manual-2"));

        assertThat(first.deliveries()).singleElement()
                .extracting("status")
                .isEqualTo(MessageDeliveryStatus.PENDING);
        assertThat(second.deliveries()).singleElement()
                .satisfies(delivery -> {
                    assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.SUPPRESSED);
                    assertThat(delivery.providerErrorCode()).isEqualTo("RATE_LIMITED");
                });
    }

    @Test
    void rateLimitStaysInsideCurrentApp() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.SMS)));
        String templateCode = "payment_reminder_sms_app_scope";
        MessageTemplate saasforgeTemplate = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        templateCode,
                        "付款提醒短信",
                        MessageChannel.SMS,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        null,
                        "请查看付款提醒",
                        "sms-provider-template",
                        "{}",
                        "{}"
                )).id()
        ));
        SecurityContext secondaryAppContext = adminContext(2L);
        MessageTemplate secondaryAppTemplate = service.publishTemplate(new PublishMessageTemplateCommand(
                secondaryAppContext, io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        secondaryAppContext, io.saasforge.metadata.MetadataScope.TENANT,
                        templateCode,
                        "付款提醒短信",
                        MessageChannel.SMS,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        null,
                        "请查看付款提醒",
                        "sms-provider-template",
                        "{}",
                        "{}"
                )).id()
        ));

        MessageRequestResult saasforgeRequest = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "bill",
                "bill-1",
                Map.of(),
                List.of(new TemplateBinding(MessageChannel.SMS, saasforgeTemplate.templateCode(), true)),
                fixedRecipients(RecipientType.PHONE_NUMBER, null, PHONE_HASH, "852****1234", MessageChannel.SMS),
                "platform-rate-limit-app-scope",
                60
        ));
        MessageRequestResult secondaryAppRequest = service.sendManual(new SendManualNotificationCommand(
                secondaryAppContext,
                MessageType.TRANSACTIONAL,
                "bill",
                "bill-2",
                Map.of(),
                List.of(new TemplateBinding(MessageChannel.SMS, secondaryAppTemplate.templateCode(), true)),
                fixedRecipients(RecipientType.PHONE_NUMBER, null, PHONE_HASH, "852****1234", MessageChannel.SMS),
                "app-b-rate-limit-app-scope",
                60
        ));

        assertThat(saasforgeRequest.deliveries()).singleElement()
                .extracting("status")
                .isEqualTo(MessageDeliveryStatus.PENDING);
        assertThat(secondaryAppRequest.deliveries()).singleElement()
                .extracting("status")
                .isEqualTo(MessageDeliveryStatus.PENDING);
    }

    @Test
    void rejectsInvalidRuleBeforeAllocatingIdOrSaving() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        AtomicLong ids = new AtomicLong(1000L);
        MessageRuleValidator validator = new MessageRuleValidator(
                new DefaultEventCatalog(List.of()),
                new DefaultActionCatalog(List.of()),
                repository,
                new TemplateVariableSchemaParser()
        );
        var publicationCatalog1 = new NotificationRuleCatalog(repository);
        NotificationApplicationService service = new NotificationApplicationService(
                repository,
                publicationCatalog1,
                validator,
                new SimpleMessageTemplateRenderer(),
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class),
                recipientStrategyCatalog(),
                new RecipientStrategyBindingJsonCodec(),
                new RecipientChannelPlanner(),
                ids::incrementAndGet,
                clock,
                io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.create(repository, clock)
        );

        assertThatThrownBy(() -> io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "unknown-event",
                "未知事件",
                MessageTriggerKey.event("unknown.event", 1),
                null,
                null,
                List.of(),
                List.of(),
                0
        )))
                .isInstanceOfSatisfying(NotificationException.class, exception -> {
                    assertThat(exception.errorType()).isEqualTo(ErrorType.BAD_REQUEST);
                    assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TRIGGER_UNKNOWN");
                });
        assertThat(ids).hasValue(1000L);
        assertThat(repository.findEnabledEventRules(
                1L,
                1L,
                MessageTriggerKey.event("unknown.event", 1)
        )).isEmpty();
    }

    @Test
    void rejectsUnknownTemplateRouteStrategy() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.SMS)));
        MessageTemplate template = publishSmsTemplate(
                service,
                "unknown_route_strategy_sms",
                "短信 {{nodeName}}",
                "SMS_1",
                "{\"providerParameterKeys\":[\"nodeName\"]}"
        );

        assertThatThrownBy(() -> io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "unknown_route_strategy_rule",
                "未知模板路由策略",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(
                        MessageChannel.SMS,
                        template.templateCode(),
                        true,
                        new TemplateRouteStrategyBinding("UNKNOWN_TEMPLATE_ROUTE", true, Map.of()),
                        List.of(new TemplateRouteBinding("ANY", template.templateCode())),
                        TemplateRouteFallbackPolicy.FAIL
                )),
                fixedRecipients(RecipientType.PHONE_NUMBER, "+8613850010000", MessageChannel.SMS),
                0
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_ROUTE_STRATEGY_UNKNOWN"));
    }

    @Test
    void rejectsDuplicateTemplateRouteKeys() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.SMS)),
                smsRegionRouteStrategyCatalog()
        );
        MessageTemplate mainland = publishSmsTemplate(
                service,
                "duplicate_route_mainland_sms",
                "大陆 {{nodeName}}",
                "SMS_1",
                "{\"providerParameterKeys\":[\"nodeName\"]}"
        );
        MessageTemplate hongKong = publishSmsTemplate(
                service,
                "duplicate_route_hk_sms",
                "香港 {{nodeName}}",
                null,
                "{\"providerSendMode\":\"DIRECT_CONTENT\"}"
        );

        assertThatThrownBy(() -> io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "duplicate_route_key_rule",
                "重复模板路由值",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(
                        MessageChannel.SMS,
                        mainland.templateCode(),
                        true,
                        new TemplateRouteStrategyBinding("SMS_REGION", true, Map.of()),
                        List.of(
                                new TemplateRouteBinding("HONG_KONG", mainland.templateCode()),
                                new TemplateRouteBinding("HONG_KONG", hongKong.templateCode())
                        ),
                        TemplateRouteFallbackPolicy.FAIL
                )),
                fixedRecipients(RecipientType.PHONE_NUMBER, "+85251234567", MessageChannel.SMS),
                0
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_ROUTE_DUPLICATE_KEY"));
    }

    @Test
    void rejectsTemplateRouteMessageTypeMismatch() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.SMS)),
                smsRegionRouteStrategyCatalog()
        );
        MessageTemplate mainland = publishSmsTemplate(
                service,
                "route_type_mainland_sms",
                "大陆 {{nodeName}}",
                "SMS_1",
                "{\"providerParameterKeys\":[\"nodeName\"]}",
                MessageType.TRANSACTIONAL
        );
        MessageTemplate hongKong = publishSmsTemplate(
                service,
                "route_type_hk_sms",
                "香港 {{nodeName}}",
                null,
                "{\"providerSendMode\":\"DIRECT_CONTENT\"}",
                MessageType.OPERATIONS
        );

        assertThatThrownBy(() -> io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "route_message_type_mismatch_rule",
                "模板路由消息类型不一致",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(smsRegionBinding(mainland.templateCode(), hongKong.templateCode())),
                fixedRecipients(RecipientType.PHONE_NUMBER, "+85251234567", MessageChannel.SMS),
                0
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_ROUTE_MESSAGE_TYPE_MISMATCH"));
    }

    @Test
    void createsActionRuleWithCanonicalTriggerKey() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        AtomicLong ids = new AtomicLong(1000L);
        MessageRuleValidator validator = new MessageRuleValidator(
                new DefaultEventCatalog(List.of()),
                workflowActionCatalog(),
                repository,
                new TemplateVariableSchemaParser()
        );
        var publicationCatalog2 = new NotificationRuleCatalog(repository);
        NotificationApplicationService service = new NotificationApplicationService(
                repository,
                publicationCatalog2,
                validator,
                new SimpleMessageTemplateRenderer(),
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class),
                recipientStrategyCatalog(),
                new RecipientStrategyBindingJsonCodec(),
                new RecipientChannelPlanner(),
                ids::incrementAndGet,
                clock,
                io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.create(repository, clock)
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "workflow_node_submitted",
                        "流程节点已提交",
                        MessageChannel.INBOX,
                        MessageType.OPERATIONS,
                        "zh-HK",
                        1,
                        "流程节点已提交",
                        "流程节点已提交",
                        null,
                        "{}",
                        "{}"
                )).id()
        ));
        MessageTriggerKey triggerKey = MessageTriggerKey.action(
                "workflow.node.submit",
                ActionOutcome.SUCCEEDED,
                1
        );

        var rule = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow-node-submitted",
                "流程节点提交通知",
                triggerKey,
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        assertThat(rule.triggerKey()).isEqualTo(triggerKey);
        assertThat(repository.findEnabledEventRules(1L, 1L, triggerKey)).containsExactly(rule);
    }

    @Test
    void listsUpdatesAndTogglesEventRules() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));

        MessageEventRule created = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow_node_opened_rule",
                "流程节点打开规则",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                List.<NotificationContextEnrichmentBinding>of(),
                150,
                30, null
        ));
        assertThat(created.createdBy()).isEqualTo(1001L);
        assertThat(created.updatedBy()).isEqualTo(1001L);
        assertThat(created.versionNo()).isEqualTo(1L);
        assertThat(created.priority()).isEqualTo(150);

        MessageEventRulePage page = service.listEventRules(new ListMessageEventRulesQuery(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow_node",
                MessageEventRuleStatus.ENABLED,
                1,
                20
        ));
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).extracting(MessageEventRule::ruleCode)
                .containsExactly("workflow_node_opened_rule");

        MessageEventRule updated = service.updateEventRule(new UpdateMessageEventRuleCommand(
                maintenanceContext(2001L), io.saasforge.metadata.MetadataScope.TENANT,
                created.id(),
                "流程节点打开规则-更新",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                List.<NotificationContextEnrichmentBinding>of(),
                175,
                60,
                service.eventRulePublication(maintenanceContext(2001L), created).versionNo(), null
        ));
        assertThat(updated.createdBy()).isEqualTo(1001L);
        assertThat(updated.updatedBy()).isEqualTo(2001L);
        assertThat(updated.versionNo()).isEqualTo(2L);
        assertThat(updated.ruleName()).isEqualTo("流程节点打开规则-更新");
        assertThat(updated.priority()).isEqualTo(175);
        assertThat(updated.throttlePolicy()).contains("60");

        MessageEventRule disabled = service.disableEventRule(new DisableMessageEventRuleCommand(
                maintenanceContext(3001L), io.saasforge.metadata.MetadataScope.TENANT,
                created.id()
        ));
        assertThat(disabled.createdBy()).isEqualTo(1001L);
        assertThat(disabled.updatedBy()).isEqualTo(2001L);
        assertThat(disabled.versionNo()).isEqualTo(2L);
        assertThat(repository.findEventRuleById(1L, 1L, created.id()).orElseThrow().updatedBy()).isEqualTo(3001L);
        assertThat(disabled.status()).isEqualTo(MessageEventRuleStatus.DISABLED);
        assertThat(repository.findEnabledEventRules(
                1L,
                1L,
                MessageTriggerKey.event("workflow.node-opened", 1)
        )).isEmpty();

        MessageEventRule enabled = service.enableEventRule(new EnableMessageEventRuleCommand(
                maintenanceContext(4001L), io.saasforge.metadata.MetadataScope.TENANT,
                created.id()
        ));
        assertThat(enabled.createdBy()).isEqualTo(1001L);
        assertThat(enabled.updatedBy()).isEqualTo(2001L);
        assertThat(enabled.versionNo()).isEqualTo(3L);
        assertThat(repository.findEventRuleById(1L, 1L, created.id()).orElseThrow().updatedBy()).isEqualTo(4001L);
        assertThat(enabled.status()).isEqualTo(MessageEventRuleStatus.ENABLED);
        assertThat(repository.findEnabledEventRules(
                1L,
                1L,
                MessageTriggerKey.event("workflow.node-opened", 1)
        )).extracting(MessageEventRule::id).containsExactly(created.id());
    }

    @Test
    void dryRunsExactDraftTemplateWithoutPublishedFallback() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX))
        );
        MessageTemplate draft = service.createTemplate(templateCommand("draft_template_test"));

        MessageTemplateTestResult result = service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                draft.id(),
                Map.of("nodeName", "KYC"),
                false,
                null,
                null,
                null
        ));

        assertThat(result.dryRun()).isTrue();
        assertThat(result.success()).isTrue();
        assertThat(result.templateId()).isEqualTo(draft.id());
        assertThat(result.templateVersion()).isEqualTo(1);
        assertThat(result.templateStatus()).isEqualTo(MessageTemplateStatus.DRAFT);
        assertThat(result.requestId()).isNull();
        assertThat(result.deliveries()).isEmpty();
        assertThat(result.renderedTemplates()).singleElement().satisfies(preview -> {
            assertThat(preview.channel()).isEqualTo(MessageChannel.INBOX);
            assertThat(preview.contentFormat()).isEqualTo(MessageContentFormat.PLAIN_TEXT);
            assertThat(preview.subject()).isEqualTo("待处理事项");
            assertThat(preview.body()).isEqualTo("请处理 KYC");
        });
    }

    @Test
    void rejectsUnknownTemplateTestVariable() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX))
        );
        MessageTemplate draft = service.createTemplate(templateCommand("unknown_template_test_variable"));

        assertThatThrownBy(() -> service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                draft.id(),
                Map.of("nodeName", "KYC", "tenantId", "999"),
                false,
                null,
                null,
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_TEST_VARIABLE_UNKNOWN"));
    }

    @Test
    void rejectsInvalidTypedTemplateTestVariable() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX))
        );
        MessageTemplate draft = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "typed_template_test_variable",
                "类型变量模板",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "订单 {{orderId}}",
                "金额 {{amount}}",
                null,
                """
                        {
                          "orderId":{"type":"LONG_ID","required":true},
                          "amount":{"type":"DECIMAL","required":true},
                          "confirmed":{"type":"BOOLEAN","required":false},
                          "businessDate":{"type":"DATE","required":false},
                          "sentAt":{"type":"DATETIME","required":false}
                        }
                        """,
                "{}"
        ));

        assertThatThrownBy(() -> service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                draft.id(),
                Map.of("orderId", "not-a-long", "amount", "10.5"),
                false,
                null,
                null,
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_TEST_VARIABLE_TYPE_INVALID"));
    }

    @Test
    void dryRunsOnlySelectedSupportedTemplateChannel() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(
                        new RecordingChannel(MessageChannel.INBOX),
                        new RecordingChannel(MessageChannel.EMAIL)
                )
        );
        MessageTemplate draft = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "multi_channel_template_test",
                "多通道模板",
                List.of(MessageChannel.INBOX, MessageChannel.EMAIL),
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "通知 {{nodeName}}",
                "请处理 {{nodeName}}",
                null,
                "{\"nodeName\":{\"type\":\"STRING\",\"required\":true}}",
                "{}"
        ));

        MessageTemplateTestResult result = service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                draft.id(),
                Map.of("nodeName", "KYC"),
                false,
                MessageChannel.EMAIL,
                null,
                null
        ));

        assertThat(result.renderedTemplates()).singleElement()
                .extracting(MessageTemplateTestResult.RenderedTemplatePreview::channel)
                .isEqualTo(MessageChannel.EMAIL);
        assertThatThrownBy(() -> service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                draft.id(),
                Map.of("nodeName", "KYC"),
                false,
                MessageChannel.SMS,
                null,
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo(
                        "NOTIFICATION_TEMPLATE_TEST_CHANNEL_NOT_SUPPORTED"
                ));
    }

    @Test
    void dryRunEmailTemplateReturnsResolvedSignatureAndAttachmentSummary() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        repository.saveChannelAccount(emailAccount("""
                {"defaultSignature":{"textTemplate":"Support {{senderName}}","htmlTemplate":"<p>Support {{senderName}}</p>"}}
                """));
        RecordingAttachmentFilePort filePort = new RecordingAttachmentFilePort();
        filePort.descriptors.put(
                "FILE_GUIDE",
                new EmailAttachmentDescriptor("FILE_GUIDE", "guide.pdf", "application/pdf", 128L, "sha-guide")
        );
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.EMAIL, "email", "email")),
                filePort
        );
        MessageTemplate draft = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "email_template_test_preview",
                "邮件模板预览",
                MessageChannel.EMAIL,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "通知 {{nodeName}}",
                "请处理 {{nodeName}}",
                null,
                "{\"nodeName\":{\"type\":\"STRING\",\"required\":true}}",
                """
                        {
                          "email": {
                            "signature": {"mode":"ACCOUNT_DEFAULT"},
                            "attachments": [
                              {"source":"STATIC_FILE","fileCode":"FILE_GUIDE","required":true}
                            ]
                          }
                        }
                        """
        ));

        MessageTemplateTestResult result = service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                draft.id(),
                Map.of("nodeName", "KYC"),
                false,
                MessageChannel.EMAIL,
                null,
                null
        ));

        assertThat(result.renderedTemplates()).singleElement().satisfies(preview -> {
            assertThat(preview.body()).isEqualTo("请处理 KYC\n\nSupport Platform Console");
            assertThat(preview.emailSignatureMode()).isEqualTo("ACCOUNT_DEFAULT");
            assertThat(preview.attachments()).singleElement().satisfies(attachment -> {
                assertThat(attachment.filename()).isEqualTo("guide.pdf");
                assertThat(attachment.contentType()).isEqualTo("application/pdf");
                assertThat(attachment.sizeBytes()).isEqualTo(128L);
                assertThat(attachment.resolutionStatus()).isEqualTo("RESOLVED");
            });
        });
    }

    @Test
    void dryRunMarkdownEmailReturnsFinalHtmlAndSafeSkippedAttachmentSummary() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.EMAIL, "email", "email"))
        );
        MessageTemplate draft = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "markdown_email_template_test_preview",
                "Markdown 邮件模板预览",
                MessageChannel.EMAIL,
                MessageType.TRANSACTIONAL,
                MessageContentFormat.MARKDOWN,
                "zh-HK",
                1,
                "通知 {{nodeName}}",
                "**请处理 {{nodeName}}**",
                null,
                """
                        {
                          "nodeName":{"type":"STRING","required":true},
                          "kycReportFileCode":{"type":"STRING","required":false},
                          "bizType":{"type":"STRING","required":false},
                          "bizId":{"type":"STRING","required":false}
                        }
                        """,
                """
                        {
                          "email": {
                            "signature": {
                              "mode":"TEMPLATE_CUSTOM",
                              "contentTemplate":"<p>Support Platform Console</p>"
                            },
                            "attachments": [
                              {
                                "source":"CONTEXT_FILE",
                                "variableName":"kycReportFileCode",
                                "required":false,
                                "binding":{
                                  "bizTypeField":"bizType",
                                  "bizIdField":"bizId",
                                  "bizRole":"document_report"
                                }
                              }
                            ]
                          }
                        }
                        """
        ));

        MessageTemplateTestResult result = service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                draft.id(),
                Map.of("nodeName", "KYC"),
                false,
                MessageChannel.EMAIL,
                null,
                null
        ));

        assertThat(result.renderedTemplates()).singleElement().satisfies(preview -> {
            assertThat(preview.contentFormat()).isEqualTo(MessageContentFormat.HTML);
            assertThat(preview.body())
                    .contains("<strong>请处理 KYC</strong>", "Support Platform Console", "saasforge-email-signature");
            assertThat(preview.attachments()).singleElement().satisfies(attachment -> {
                assertThat(attachment.filename()).isEqualTo("未命名附件");
                assertThat(attachment.resolutionStatus()).isEqualTo("SKIPPED");
                assertThat(attachment.errorCode()).isEqualTo("EMAIL_ATTACHMENT_CONTEXT_MISSING");
            });
        });
    }

    @Test
    void liveSendsExactDraftTemplateToCurrentInboxUser() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel inbox = new RecordingChannel(MessageChannel.INBOX);
        NotificationApplicationService service = newService(repository, List.of(inbox));
        MessageTemplate draft = service.createTemplate(templateCommand("draft_template_live_test"));

        MessageTemplateTestResult result = service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                draft.id(),
                Map.of("nodeName", "KYC"),
                true,
                MessageChannel.INBOX,
                null,
                null
        ));

        assertThat(result.dryRun()).isFalse();
        assertThat(result.success()).isTrue();
        assertThat(result.requestId()).isNotNull();
        assertThat(result.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.channel()).isEqualTo(MessageChannel.INBOX);
            assertThat(delivery.target()).isEqualTo("当前系统用户");
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.SENT);
        });
        assertThat(repository.findRequestById(1L, 1L, result.requestId())).hasValueSatisfying(request -> {
            assertThat(request.requestSource()).isEqualTo(io.saasforge.notification.domain.MessageRequestSource.MANUAL);
            assertThat(request.ruleId()).isNull();
            assertThat(request.bizType()).isEqualTo("NOTIFICATION_TEMPLATE_TEST");
            assertThat(request.bizId()).isEqualTo(draft.id().toString());
        });
        assertThat(repository.findDeliveryById(1L, result.deliveries().getFirst().id()))
                .hasValueSatisfying(delivery -> {
                    assertThat(delivery.templateId()).isEqualTo(draft.id());
                    assertThat(delivery.templateVersion()).isEqualTo(draft.version());
                });
        assertThat(inbox.sent).singleElement().satisfies(sent -> {
            assertThat(sent.recipientType()).isEqualTo(RecipientType.SYS_USER);
            assertThat(sent.recipientId()).isEqualTo("1001");
        });
        assertThat(repository.findTemplateById(1L, 1L, draft.id()))
                .get()
                .extracting(MessageTemplate::status)
                .isEqualTo(MessageTemplateStatus.DRAFT);
    }

    @Test
    void httpTemplateTestReportsAcceptedJobWithoutClaimingRemoteSuccess() {
        var repository = new InMemoryNotificationRepository();
        var dispatch = org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class);
        repository.saveChannelAccount(new MessageChannelAccount(9402L, 1L, 1L,
                MessageChannel.HTTP_CALLBACK, "http-callback", "回调目标", null, null, 0,
                MessageChannelAccountStatus.ENABLED, "{}", null, null, null, null, null,
                clock.instant(), clock.instant(), 0L, 9403L, "/accepted", 1001L, 1001L));
        org.mockito.Mockito.when(dispatch.httpJobId(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(9404L);
        org.mockito.Mockito.when(dispatch.dispatchHttp(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    DispatchMessageDeliveryCommand command = invocation.getArgument(0);
                    return repository.findDeliveryById(command.context().tenantId(), command.deliveryId()).orElseThrow();
                });
        var service = newService(repository, List.of(), dispatch);
        var draft = service.createTemplate(new CreateMessageTemplateCommand(adminContext(),
                io.saasforge.metadata.MetadataScope.TENANT, "http-accepted-test", "HTTP test",
                List.of(MessageChannel.HTTP_CALLBACK), MessageType.OPERATIONS, "zh-CN", 1,
                "test", "test", null, "{}", "{}"));
        var result = service.testTemplate(new TestMessageTemplateCommand(adminContext(),
                io.saasforge.metadata.MetadataScope.TENANT, draft.id(), Map.of(), true,
                MessageChannel.HTTP_CALLBACK, new TestMessageRecipient(null, null, 9402L), null));
        assertThat(result.success()).isTrue();
        assertThat(result.status()).isEqualTo("ACCEPTED");
        assertThat(result.message()).contains("已受理").doesNotContain("投递成功");
        assertThat(result.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.PENDING);
            assertThat(delivery.asyncJobId()).isEqualTo(9404L);
            assertThat(delivery.target()).isEqualTo("HTTP 回调 回调目标");
        });
    }

    @Test
    void liveSendsExactDraftTemplateToSmsEmailAndDingTalkTargets() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        repository.saveChannelAccount(dingTalkAccount(
                9401L,
                "ops-alerts",
                "运营提醒群",
                MessageChannelAccountStatus.ENABLED
        ));
        RecordingChannel sms = new RecordingChannel(MessageChannel.SMS);
        RecordingChannel email = new RecordingChannel(MessageChannel.EMAIL);
        RecordingChannel dingTalk = new RecordingChannel(MessageChannel.DINGTALK, "dingtalk-robot", "ops-alerts");
        NotificationApplicationService service = newService(repository, List.of(sms, email, dingTalk));
        MessageTemplate smsDraft = service.createTemplate(smsTemplateCommand("draft_template_sms_test"));
        MessageTemplate emailDraft = service.createTemplate(emailTemplateCommand("draft_template_email_test"));
        MessageTemplate dingTalkDraft = service.createTemplate(dingTalkTemplateCommand("draft_template_dingtalk_test"));

        MessageTemplateTestResult smsResult = service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT, smsDraft.id(), Map.of("nodeName", "KYC"), true, MessageChannel.SMS,
                new TestMessageRecipient("158 5057-0616", null, null), "调试签名"
        ));
        MessageTemplateTestResult emailResult = service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT, emailDraft.id(), Map.of("nodeName", "KYC"), true, MessageChannel.EMAIL,
                new TestMessageRecipient(null, "qa@example.com", null), null
        ));
        MessageTemplateTestResult dingTalkResult = service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT, dingTalkDraft.id(), Map.of("paymentNo", "PAY-1"), true, MessageChannel.DINGTALK,
                new TestMessageRecipient(null, null, 9401L), null
        ));

        assertThat(smsResult.success()).isTrue();
        assertThat(emailResult.success()).isTrue();
        assertThat(dingTalkResult.success()).isTrue();
        assertThat(sms.sent).singleElement().satisfies(sent -> {
            assertThat(sent.recipientId()).isEqualTo("+8615850570616");
            assertThat(sent.providerSignName()).isEqualTo("调试签名");
        });
        assertThat(email.sent).singleElement()
                .extracting(SendMessageCommand::recipientId)
                .isEqualTo("qa@example.com");
        assertThat(dingTalk.sent).singleElement().satisfies(sent -> {
            assertThat(sent.recipientId()).isEqualTo("ops-alerts");
            assertThat(sent.accountId()).isEqualTo(9401L);
        });
    }

    @Test
    void rejectsArchivedTemplateAndInvalidLiveTargetsBeforeDelivery() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel inbox = new RecordingChannel(MessageChannel.INBOX);
        NotificationApplicationService service = newService(repository, List.of(inbox));
        MessageTemplate published = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand("archived_template_test")).id()
        ));
        MessageTemplate archived = service.deleteTemplate(new DeleteMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT, published.id()
        ));
        MessageTemplate liveDraft = service.createTemplate(templateCommand("missing_live_channel_test"));

        assertThat(service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT, archived.id(), Map.of("nodeName", "KYC"), false, null, null, null
        )).templateStatus()).isEqualTo(MessageTemplateStatus.ARCHIVED);
        assertThatThrownBy(() -> service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT, archived.id(), Map.of("nodeName", "KYC"), true, MessageChannel.INBOX, null, null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_TEST_ARCHIVED"));
        assertThatThrownBy(() -> service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT, liveDraft.id(), Map.of("nodeName", "KYC"), true, null, null, null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_TEST_CHANNEL_REQUIRED"));
        assertThat(inbox.sent).isEmpty();
    }

    @Test
    void isolatesTemplateTestsByTenantAndReturnsSafeProviderFailureSummary() throws Exception {
        String providerError = "SMTP rejected qa@example.com with credential=secret";
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel email = new RecordingChannel(
                MessageChannel.EMAIL,
                new SendMessageResult(
                        false, null, "550", "SMTP_REJECTED", providerError, null,
                        SendFailureDisposition.PERMANENT
                )
        );
        NotificationApplicationService service = newService(repository, List.of(email));
        MessageTemplate draft = service.createTemplate(emailTemplateCommand("safe_template_failure_test"));

        assertThatThrownBy(() -> service.testTemplate(new TestMessageTemplateCommand(
                tenant2AdminContext(), io.saasforge.metadata.MetadataScope.TENANT, draft.id(), Map.of("nodeName", "KYC"), false, null, null, null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_NOT_FOUND"));

        MessageTemplateTestResult result = service.testTemplate(new TestMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT, draft.id(), Map.of("nodeName", "KYC"), true, MessageChannel.EMAIL,
                new TestMessageRecipient(null, "qa@example.com", null), null
        ));

        assertThat(result.success()).isFalse();
        assertThat(result.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.FAILED);
            assertThat(delivery.providerErrorCode()).isEqualTo("SMTP_REJECTED");
        });
        assertThat(new tools.jackson.databind.json.JsonMapper().writeValueAsString(result))
                .doesNotContain(providerError, "qa@example.com", "providerErrorMessage");
    }

    @Test
    void dryRunsEventRuleAndReturnsRenderedPreview() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        MessageEventRule rule = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow_node_debug_rule",
                "流程节点调试规则",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        MessageEventRuleTestResult result = service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                false,
                null,
                null,
                null
        ));

        assertThat(result.dryRun()).isTrue();
        assertThat(result.success()).isTrue();
        assertThat(result.status()).isEqualTo(MessageEventRuleTestResult.STATUS_OK);
        assertThat(result.requestId()).isNull();
        assertThat(result.renderedBindings()).singleElement().satisfies(preview -> {
            assertThat(preview.channel()).isEqualTo(MessageChannel.INBOX);
            assertThat(preview.contentFormat()).isEqualTo(MessageContentFormat.PLAIN_TEXT);
            assertThat(preview.body()).isEqualTo("请处理 KYC");
        });
        assertThat(result.recipientDiagnostics()).singleElement()
                .extracting(MessageEventRuleTestResult.RecipientStrategyDiagnostic::status)
                .isEqualTo("RESOLVED");
        assertThat(repository.findRequestByIdempotencyKey(1L, 1L, "test:" + rule.id() + ":unused")).isEmpty();
    }

    @Test
    void dryRunEventRuleDiagnosesTriggerFieldRecipientBeforeTemplateVariableFiltering() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        MessageRecipientStrategyCatalog catalog = new MessageRecipientStrategyCatalog(List.of(
                new FixedRecipientsStrategyResolver(),
                new TriggerFieldRecipientStrategyResolver()
        ));
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX)),
                catalog
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand("workflow_node_trigger_field_recipient")).id()
        ));
        MessageEventRule rule = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow_node_trigger_field_recipient_rule",
                "触发字段收件人诊断规则",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                List.of(new RecipientStrategyBinding(
                        TriggerFieldRecipientStrategyResolver.STRATEGY_TYPE,
                        List.of(MessageChannel.INBOX),
                        true,
                        Map.of(
                                "recipientType", RecipientType.CUSTOMER.name(),
                                "recipientIdField", "customerId"
                        )
                )),
                0
        ));

        MessageEventRuleTestResult result = service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of(
                        "nodeName", "KYC",
                        "customerId", "5001"
                ),
                null,
                null,
                false,
                null,
                null,
                null
        ));

        assertThat(result.recipientDiagnostics()).singleElement().satisfies(diagnostic -> {
            assertThat(diagnostic.status()).isEqualTo("RESOLVED");
            assertThat(diagnostic.resolvedCount()).isEqualTo(1);
        });
    }

    @Test
    void dryRunEventRuleFailsWhenRequiredVariableMissing() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        MessageEventRule rule = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow_node_missing_var",
                "缺变量调试规则",
                MessageTriggerKey.event("workflow.node-opened", 1),
                null,
                null,
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        assertThatThrownBy(() -> service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of(),
                null,
                null,
                false,
                null,
                null,
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception -> {
            assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_TEMPLATE_VARIABLE_MISSING");
            assertThat(exception.getMessage()).contains("nodeName");
        });
    }

    @Test
    void liveSendEventRuleRequiresE164PhoneAndRejectsDisabledRule() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel sms = new RecordingChannel(MessageChannel.SMS);
        NotificationApplicationService service = newService(repository, List.of(sms));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "debug_sms_code",
                        "短信通知",
                        MessageChannel.SMS,
                        MessageType.TRANSACTIONAL,
                        "zh-HK",
                        1,
                        null,
                        "请处理 {{nodeName}}",
                        null,
                        "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                        "{\"providerSendMode\":\"DIRECT_CONTENT\"}"
                )).id()
        ));
        MessageEventRule rule = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "sms_debug_rule",
                "短信调试规则",
                MessageTriggerKey.event("workflow.node-opened", 1),
                null,
                null,
                List.of(new TemplateBinding(MessageChannel.SMS, template.templateCode(), true)),
                fixedRecipients(RecipientType.PHONE_NUMBER, "+85251234567", MessageChannel.SMS),
                0
        ));

        assertThatThrownBy(() -> service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                true,
                MessageChannel.SMS,
                new TestMessageRecipient(null, null, null),
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_RULE_TEST_TARGET_INVALID")
        );

        MessageEventRuleTestResult live = service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                true,
                MessageChannel.SMS,
                new TestMessageRecipient("15850570616", null, null),
                "调试签名"
        ));
        assertThat(live.dryRun()).isFalse();
        assertThat(live.success()).isTrue();
        assertThat(live.requestId()).isNotNull();
        assertThat(live.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.channel()).isEqualTo(MessageChannel.SMS);
            assertThat(delivery.target()).isEqualTo("手机号 +861****0616");
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.SENT);
        });
        assertThat(sms.sent).singleElement().satisfies(sent -> {
            assertThat(sent.recipientId()).isEqualTo("+8615850570616");
            assertThat(sent.body()).isEqualTo("请处理 KYC");
            assertThat(sent.providerSignName()).isEqualTo("调试签名");
        });
        assertThat(live.recipientDiagnostics()).singleElement()
                .extracting(MessageEventRuleTestResult.RecipientStrategyDiagnostic::strategyType)
                .isEqualTo("FIXED_RECIPIENTS");

        MessageEventRule disabled = service.disableEventRule(new DisableMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id()
        ));
        MessageEventRuleTestResult disabledDryRun = service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                disabled.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                false,
                null,
                null,
                null
        ));
        assertThat(disabledDryRun.success()).isTrue();
        assertThat(disabledDryRun.status()).isEqualTo(MessageEventRuleTestResult.STATUS_RULE_DISABLED);

        assertThatThrownBy(() -> service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                disabled.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                true,
                MessageChannel.SMS,
                new TestMessageRecipient("15850570616", null, null),
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_RULE_DISABLED")
        );
    }

    @Test
    void liveSendsEmailToTemporaryRecipientWithoutChangingRuleStrategy() throws Exception {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel email = new RecordingChannel(MessageChannel.EMAIL);
        NotificationApplicationService service = newService(repository, List.of(email));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(emailTemplateCommand("debug_email")).id()
        ));
        MessageEventRule rule = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "email_debug_rule",
                "邮件调试规则",
                MessageTriggerKey.event("workflow.node-opened", 1),
                null,
                null,
                List.of(new TemplateBinding(MessageChannel.EMAIL, template.templateCode(), true)),
                fixedRecipients(RecipientType.EMAIL_ADDRESS, "original@example.com", MessageChannel.EMAIL),
                0
        ));

        assertThatThrownBy(() -> service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                true,
                MessageChannel.EMAIL,
                new TestMessageRecipient(null, "not-an-email", null),
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_RULE_TEST_TARGET_INVALID"));

        assertThatThrownBy(() -> service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                true,
                MessageChannel.EMAIL,
                new TestMessageRecipient("+8615850570616", "qa@example.com", null),
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_RULE_TEST_TARGET_INVALID"));

        MessageEventRuleTestResult live = service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                true,
                MessageChannel.EMAIL,
                new TestMessageRecipient(null, "qa@example.com", null),
                null
        ));

        assertThat(live.success()).isTrue();
        assertThat(live.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.channel()).isEqualTo(MessageChannel.EMAIL);
            assertThat(delivery.target()).isEqualTo("邮箱 q***@example.com");
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.SENT);
        });
        assertThat(new tools.jackson.databind.json.JsonMapper().writeValueAsString(live))
                .contains("q***@example.com")
                .doesNotContain("qa@example.com", "recipientId", "bodySnapshot", "channelPayloadSnapshot");
        assertThat(email.sent).singleElement().satisfies(sent -> {
            assertThat(sent.recipientType()).isEqualTo(RecipientType.EMAIL_ADDRESS);
            assertThat(sent.recipientId()).isEqualTo("qa@example.com");
        });
        assertThat(rule.recipientStrategy()).contains("original@example.com");
    }

    @Test
    void liveSendResultDoesNotExposeProviderErrorDetails() throws Exception {
        String providerError = "SMTP rejected qa@example.com with credential=secret";
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel email = new RecordingChannel(
                MessageChannel.EMAIL,
                new SendMessageResult(
                        false,
                        null,
                        "550",
                        "SMTP_REJECTED",
                        providerError,
                        null,
                        SendFailureDisposition.PERMANENT
                )
        );
        NotificationApplicationService service = newService(repository, List.of(email));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(emailTemplateCommand("debug_email_failure")).id()
        ));
        MessageEventRule rule = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "email_debug_failure_rule",
                "邮件失败调试规则",
                MessageTriggerKey.event("workflow.node-opened", 1),
                null,
                null,
                List.of(new TemplateBinding(MessageChannel.EMAIL, template.templateCode(), true)),
                fixedRecipients(RecipientType.EMAIL_ADDRESS, "original@example.com", MessageChannel.EMAIL),
                0
        ));

        MessageEventRuleTestResult live = service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                true,
                MessageChannel.EMAIL,
                new TestMessageRecipient(null, "qa@example.com", null),
                null
        ));

        assertThat(live.success()).isFalse();
        assertThat(live.message()).contains("SMTP_REJECTED", "q***@example.com").doesNotContain(providerError);
        assertThat(live.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.target()).isEqualTo("邮箱 q***@example.com");
            assertThat(delivery.providerErrorCode()).isEqualTo("SMTP_REJECTED");
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.FAILED);
        });
        assertThat(new tools.jackson.databind.json.JsonMapper().writeValueAsString(live))
                .doesNotContain(providerError, "qa@example.com", "providerErrorMessage");
    }

    @Test
    void liveSendsInboxToCurrentSysUser() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel inbox = new RecordingChannel(MessageChannel.INBOX);
        NotificationApplicationService service = newService(repository, List.of(inbox));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand("debug_inbox")).id()
        ));
        MessageEventRule rule = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "inbox_debug_rule",
                "站内信调试规则",
                MessageTriggerKey.event("workflow.node-opened", 1),
                null,
                null,
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        assertThatThrownBy(() -> service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                true,
                MessageChannel.INBOX,
                new TestMessageRecipient(null, "spoofed@example.com", null),
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_RULE_TEST_TARGET_INVALID"));

        MessageEventRuleTestResult live = service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                true,
                MessageChannel.INBOX,
                null,
                null
        ));

        assertThat(live.success()).isTrue();
        assertThat(live.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.channel()).isEqualTo(MessageChannel.INBOX);
            assertThat(delivery.target()).isEqualTo("当前系统用户");
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.SENT);
        });
        assertThat(inbox.sent).singleElement().satisfies(sent -> {
            assertThat(sent.recipientType()).isEqualTo(RecipientType.SYS_USER);
            assertThat(sent.recipientId()).isEqualTo("1001");
        });
        assertThat(repository.findInboxByRecipient(1L, RecipientType.SYS_USER, "1001", 1, 20)).hasSize(1);
    }

    @Test
    void liveSendsDingTalkToSelectedEnabledAccount() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        repository.saveChannelAccount(dingTalkAccount(
                9401L,
                "ops-alerts",
                "运营提醒群",
                MessageChannelAccountStatus.ENABLED
        ));
        RecordingChannel dingTalk = new RecordingChannel(
                MessageChannel.DINGTALK,
                "dingtalk-robot",
                "ops-alerts"
        );
        NotificationApplicationService service = newService(repository, List.of(dingTalk));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                        "debug_dingtalk",
                        "钉钉调试通知",
                        MessageChannel.DINGTALK,
                        MessageType.OPERATIONS,
                        "zh-HK",
                        1,
                        "流程节点 {{nodeName}}",
                        "请处理 {{nodeName}}",
                        null,
                        "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                        "{}"
                )).id()
        ));
        MessageEventRule rule = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "dingtalk_debug_rule",
                "钉钉调试规则",
                MessageTriggerKey.event("workflow.node-opened", 1),
                null,
                null,
                List.of(new TemplateBinding(MessageChannel.DINGTALK, template.templateCode(), true)),
                fixedRecipients(RecipientType.DINGTALK_GROUP, "legacy-group", MessageChannel.DINGTALK),
                0
        ));

        assertThatThrownBy(() -> service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                true,
                MessageChannel.DINGTALK,
                new TestMessageRecipient(null, null, 9999L),
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo(
                        "NOTIFICATION_RULE_TEST_CHANNEL_ACCOUNT_UNAVAILABLE"
                ));

        MessageEventRuleTestResult live = service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                rule.id(),
                Map.of("nodeName", "KYC"),
                null,
                null,
                true,
                MessageChannel.DINGTALK,
                new TestMessageRecipient(null, null, 9401L),
                null
        ));

        assertThat(live.success()).isTrue();
        assertThat(live.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.channel()).isEqualTo(MessageChannel.DINGTALK);
            assertThat(delivery.target()).isEqualTo("钉钉群 运营提醒群");
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.SENT);
        });
        assertThat(dingTalk.sent).singleElement().satisfies(sent -> {
            assertThat(sent.recipientType()).isEqualTo(RecipientType.DINGTALK_GROUP);
            assertThat(sent.recipientId()).isEqualTo("ops-alerts");
            assertThat(sent.accountId()).isEqualTo(9401L);
        });
    }

    @Test
    void liveSendRequiresExactlyOneBindingForSelectedChannel() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.INBOX))
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand("debug_binding_selection")).id()
        ));
        MessageEventRule rule = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "binding_selection_debug_rule",
                "通道选择调试规则",
                MessageTriggerKey.event("workflow.node-opened", 1),
                null,
                null,
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                0
        ));

        assertThatThrownBy(() -> service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT, rule.id(), Map.of("nodeName", "KYC"), null, null, true,
                null, null, null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_RULE_TEST_CHANNEL_REQUIRED"));

        assertThatThrownBy(() -> service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT, rule.id(), Map.of("nodeName", "KYC"), null, null, true,
                MessageChannel.EMAIL,
                new TestMessageRecipient(null, "qa@example.com", null),
                null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_RULE_TEST_CHANNEL_NOT_BOUND"));

        service.updateEventRule(new UpdateMessageEventRuleCommand(adminContext(), io.saasforge.metadata.MetadataScope.TENANT, rule.id(), rule.ruleName(), rule.triggerKey(), null, null,
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true), new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX), List.of(), rule.priority(), 0,
                service.eventRulePublication(adminContext(), rule).versionNo(), null));

        assertThatThrownBy(() -> service.testEventRule(new TestMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT, rule.id(), Map.of("nodeName", "KYC"), null, null, true,
                MessageChannel.INBOX, null, null
        ))).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_RULE_TEST_CHANNEL_NOT_BOUND"));
    }

    @Test
    void dispatchesSmsWithProviderTemplateAndDeclaredParameterOrder() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel sms = new RecordingChannel(MessageChannel.SMS);
        NotificationApplicationService service = newService(repository, List.of(sms));
        MessageTemplate template = publishSmsTemplate(
                service,
                "123456",
                "{\"providerParameterKeys\":[\"customer\",\"dueDate\"]}"
        );
        MessageRequestResult request = service.sendManual(command(template, Map.of(
                "dueDate", "2026-07-31",
                "customer", "Ada"
        )));

        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), request.deliveries().getFirst().id()));

        assertThat(sms.sent).singleElement().satisfies(sent -> {
            assertThat(sent.providerTemplateId()).isEqualTo("123456");
            assertThat(sent.variables()).containsExactly(entry("customer", "Ada"), entry("dueDate", "2026-07-31"));
        });
    }

    @Test
    void dispatchesSharedSmsWithProviderTemplateInputs() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel sms = new RecordingChannel(MessageChannel.SMS);
        NotificationApplicationService service = newService(repository, List.of(sms));
        MessageTemplate template = MessageTemplate.draft(
                92002L,
                1L,
                null,
                "shared_verification_sms",
                "共享付款提醒短信",
                MessageChannel.SMS,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                null,
                "{{customer}} 的付款期限是 {{dueDate}}",
                "SMS_SHARED_PAYMENT_REMINDER",
                "{\"customer\":{\"type\":\"STRING\",\"required\":true},\"dueDate\":{\"type\":\"STRING\",\"required\":true}}",
                "{\"providerParameterKeys\":[\"customer\",\"dueDate\"]}",
                1001L,
                clock.instant()
        ).publish(
                1001L,
                clock.instant().plusSeconds(1)
        );
        repository.saveTemplate(template);
        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "bill",
                "bill-shared-1",
                Map.of("customer", "Ada", "dueDate", "2026-08-31"),
                List.of(new TemplateBinding(MessageChannel.SMS, template.templateCode(), true)),
                fixedRecipients(
                        RecipientType.PHONE_NUMBER,
                        null,
                        PHONE_HASH,
                        "852****1234",
                        MessageChannel.SMS
                ),
                "manual-shared-sms",
                0
        ));

        MessageDelivery delivery = service.dispatchDelivery(new DispatchMessageDeliveryCommand(
                adminContext(),
                request.deliveries().getFirst().id()
        ));

        assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(sms.sent).singleElement().satisfies(sent -> {
            assertThat(sent.providerTemplateId()).isEqualTo("SMS_SHARED_PAYMENT_REMINDER");
            assertThat(sent.variables()).containsExactly(entry("customer", "Ada"), entry("dueDate", "2026-08-31"));
        });
    }

    @Test
    void dispatchesSmsDirectContentWithoutProviderTemplateId() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel sms = new RecordingChannel(MessageChannel.SMS);
        NotificationApplicationService service = newService(repository, List.of(sms));
        MessageTemplate template = publishSmsTemplate(
                service,
                null,
                "{\"providerSendMode\":\"DIRECT_CONTENT\"}"
        );
        MessageRequestResult request = service.sendManual(command(template, Map.of(
                "customer", "Ada",
                "dueDate", "2026-07-31"
        )));

        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), request.deliveries().getFirst().id()));

        assertThat(sms.sent).singleElement().satisfies(sent -> {
            assertThat(sent.providerTemplateId()).isNull();
            assertThat(sent.variables()).isEmpty();
            assertThat(sent.body()).isEqualTo("请查看付款提醒");
        });
    }

    @Test
    void recordsActualSmsProviderCodeReturnedByRoutingChannel() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel sms = new RecordingChannel(MessageChannel.SMS, "sms-router", "aliyun-global-sms");
        NotificationApplicationService service = newService(repository, List.of(sms));
        MessageTemplate template = publishSmsTemplate(
                service,
                null,
                "{\"providerSendMode\":\"DIRECT_CONTENT\",\"providerRoute\":\"ALIYUN_GLOBAL\"}"
        );
        MessageRequestResult request = service.sendManual(command(template, Map.of("customer", "Ada")));

        MessageDelivery delivery = service.dispatchDelivery(new DispatchMessageDeliveryCommand(
                adminContext(),
                request.deliveries().getFirst().id()
        ));

        assertThat(delivery.providerCode()).isEqualTo("aliyun-global-sms");
        assertThat(sms.sent).singleElement().satisfies(sent -> {
            assertThat(sent.providerSendMode()).isEqualTo(SmsProviderSendMode.DIRECT_CONTENT);
            assertThat(sent.providerRoute()).isEqualTo("ALIYUN_GLOBAL");
        });
    }

    @Test
    void dispatchesSmsProviderOptionsFromTemplateConfig() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel sms = new RecordingChannel(MessageChannel.SMS);
        NotificationApplicationService service = newService(repository, List.of(sms));
        MessageTemplate template = publishSmsTemplate(
                service,
                null,
                """
                        {
                          "providerSendMode":"DIRECT_CONTENT",
                          "providerRoute":"ALIYUN_GLOBAL",
                          "providerSmsType":"OTP",
                          "globalRegion":"ap-southeast-5"
                        }
                        """
        );
        MessageRequestResult request = service.sendManual(command(template, Map.of("customer", "Ada")));

        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), request.deliveries().getFirst().id()));

        assertThat(sms.sent).singleElement().satisfies(sent -> assertThat(sent.providerOptions()).containsExactly(
                entry("providerSmsType", "OTP"),
                entry("globalRegion", "ap-southeast-5")
        ));
    }

    @Test
    void triggerUsesHongKongTemplateForRoutedSmsBinding() {
        MessageRequestResult result = triggerRoutedSmsForPhone("+85251234567", "route-hk");

        assertThat(result.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.PENDING);
            assertThat(delivery.templateCode()).isEqualTo("verification_sms_code_hk");
            assertThat(delivery.bodySnapshot()).isEqualTo("香港验证码 KYC");
        });
    }

    @Test
    void triggerUsesMainlandTemplateForRoutedSmsBinding() {
        MessageRequestResult result = triggerRoutedSmsForPhone("+8613850010000", "route-mainland");

        assertThat(result.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.PENDING);
            assertThat(delivery.templateCode()).isEqualTo("verification_sms_code");
            assertThat(delivery.bodySnapshot()).isEqualTo("大陆验证码 KYC");
        });
    }

    @Test
    void routedBindingFailureCreatesFailedDeliveryWhenFallbackPolicyIsFail() {
        MessageRequestResult result = triggerRoutedSmsForPhone("+14155550123", "route-unknown");

        assertThat(result.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.FAILED);
            assertThat(delivery.templateCode()).isEqualTo("verification_sms_code");
            assertThat(delivery.providerErrorCode()).isEqualTo("NOTIFICATION_TEMPLATE_ROUTE_UNRESOLVED");
        });
    }

    @Test
    void failsSmsDispatchWhenDeclaredParameterIsMissingWithoutInvokingChannel() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel sms = new RecordingChannel(MessageChannel.SMS);
        NotificationApplicationService service = newService(repository, List.of(sms));
        MessageTemplate template = publishSmsTemplate(
                service,
                "123456",
                "{\"providerParameterKeys\":[\"customer\",\"dueDate\"]}"
        );
        MessageRequestResult request = service.sendManual(command(template, Map.of("customer", "Ada")));

        var delivery = service.dispatchDelivery(new DispatchMessageDeliveryCommand(
                adminContext(),
                request.deliveries().getFirst().id()
        ));

        assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.RETRYING);
        assertThat(delivery.providerErrorCode()).isEqualTo("SMS_TEMPLATE_PARAMETERS_INVALID");
        assertThat(delivery.providerErrorMessage()).isEqualTo("SMS template parameters are invalid");
        assertThat(sms.sent).isEmpty();
    }

    @Test
    void failsSmsDispatchWhenDeclaredParameterValueIsBlankWithoutInvokingChannel() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel sms = new RecordingChannel(MessageChannel.SMS);
        NotificationApplicationService service = newService(repository, List.of(sms));
        MessageTemplate template = publishSmsTemplate(
                service,
                "123456",
                "{\"providerParameterKeys\":[\"customer\",\"dueDate\"]}"
        );
        MessageRequestResult request = service.sendManual(command(template, Map.of(
                "customer", "   ",
                "dueDate", "2026-07-31"
        )));

        var delivery = service.dispatchDelivery(new DispatchMessageDeliveryCommand(
                adminContext(),
                request.deliveries().getFirst().id()
        ));

        assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.RETRYING);
        assertThat(delivery.providerErrorCode()).isEqualTo("SMS_TEMPLATE_PARAMETERS_INVALID");
        assertThat(delivery.providerErrorMessage()).isEqualTo("SMS template parameters are invalid");
        assertThat(sms.sent).isEmpty();
    }

    @Test
    void failsSmsDispatchWhenProviderParameterKeysAreDuplicatedWithoutInvokingChannel() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        RecordingChannel sms = new RecordingChannel(MessageChannel.SMS);
        NotificationApplicationService service = newService(repository, List.of(sms));
        MessageTemplate template = publishSmsTemplate(
                service,
                "123456",
                "{\"providerParameterKeys\":[\"customer\",\"customer\"]}"
        );
        MessageRequestResult request = service.sendManual(command(template, Map.of("customer", "Ada")));

        var delivery = service.dispatchDelivery(new DispatchMessageDeliveryCommand(
                adminContext(),
                request.deliveries().getFirst().id()
        ));

        assertThat(delivery.status()).isEqualTo(MessageDeliveryStatus.RETRYING);
        assertThat(delivery.providerErrorCode()).isEqualTo("SMS_TEMPLATE_PARAMETERS_INVALID");
        assertThat(delivery.providerErrorMessage()).isEqualTo("SMS template parameters are invalid");
        assertThat(sms.sent).isEmpty();
    }

    private MessageRequestResult triggerRoutedSmsForPhone(String phoneNumber, String triggerId) {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(
                repository,
                List.of(new RecordingChannel(MessageChannel.SMS)),
                smsRegionRouteStrategyCatalog()
        );
        MessageTemplate mainland = publishSmsTemplate(
                service,
                "verification_sms_code",
                "大陆验证码 {{nodeName}}",
                "SMS_474930221",
                "{\"providerParameterKeys\":[\"nodeName\"]}"
        );
        MessageTemplate hongKong = publishSmsTemplate(
                service,
                "verification_sms_code_hk",
                "香港验证码 {{nodeName}}",
                null,
                "{\"providerSendMode\":\"DIRECT_CONTENT\",\"providerSmsType\":\"OTP\"}"
        );
        io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service, new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                "workflow_sms_region_route",
                "短信地区模板路由",
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                List.of(smsRegionBinding(mainland.templateCode(), hongKong.templateCode())),
                fixedRecipients(RecipientType.PHONE_NUMBER, phoneNumber, MessageChannel.SMS),
                0
        ));

        return service.createFromTrigger(new CreateNotificationFromTriggerCommand(
                adminContext(),
                triggerId,
                MessageTriggerKey.event("workflow.node-opened", 1),
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC")
        )).requestResult();
    }

    @Test
    void marksInboxMessageReadForCurrentRecipient() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(templateCommand()).id()
        ));
        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX),
                "manual-inbox-1",
                0
        ));
        service.dispatchDelivery(new DispatchMessageDeliveryCommand(adminContext(), request.deliveries().getFirst().id()));
        InboxMessage inbox = repository.findInboxByRecipient(1L, RecipientType.CUSTOMER, "5001").getFirst();

        InboxMessage read = service.markInboxRead(new MarkInboxReadCommand(customerContext(), inbox.id()));

        assertThat(read.status()).isEqualTo(InboxMessageStatus.READ);
        assertThat(service.listInbox(new ListInboxQuery(customerContext())))
                .singleElement()
                .extracting(InboxMessage::status)
                .isEqualTo(InboxMessageStatus.READ);
    }

    @Test
    void listsCustomerInboxWithPaginationAndTotal() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        Instant firstCreatedAt = clock.instant();
        repository.saveInbox(InboxMessage.unread(
                1001L,
                1L,
                7001L,
                RecipientType.CUSTOMER,
                "5001",
                "KYC 审核已通过",
                "您的 KYC 审核已通过",
                "document_record",
                "8001",
                "{}",
                firstCreatedAt
        ));
        repository.saveInbox(InboxMessage.unread(
                1002L,
                1L,
                7002L,
                RecipientType.CUSTOMER,
                "5001",
                "核名结果已发布",
                "请查看顾问建议",
                "catalog_query",
                "8002",
                "{}",
                firstCreatedAt.plusSeconds(1)
        ));
        repository.saveInbox(InboxMessage.unread(
                1003L,
                2L,
                7003L,
                RecipientType.CUSTOMER,
                "5001",
                "其他租户消息",
                "不应出现在当前客户收件箱",
                "catalog_query",
                "8003",
                "{}",
                firstCreatedAt.plusSeconds(2)
        ));

        InboxMessagePage page = service.listInboxPage(new ListInboxPageQuery(customerContext(), 1, 1));

        assertThat(page.total()).isEqualTo(2L);
        assertThat(page.items())
                .extracting(InboxMessage::title)
                .containsExactly("核名结果已发布");
    }

    @Test
    void countsAndMarksAllCustomerInboxRead() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        NotificationApplicationService service = newService(repository, List.of(new RecordingChannel(MessageChannel.INBOX)));
        Instant firstCreatedAt = clock.instant();
        repository.saveInbox(InboxMessage.unread(
                1001L,
                1L,
                7001L,
                RecipientType.CUSTOMER,
                "5001",
                "未读一",
                "内容一",
                "order",
                "8001",
                "{}",
                firstCreatedAt
        ));
        repository.saveInbox(InboxMessage.unread(
                1002L,
                1L,
                7002L,
                RecipientType.CUSTOMER,
                "5001",
                "未读二",
                "内容二",
                "order",
                "8002",
                "{}",
                firstCreatedAt.plusSeconds(1)
        ));
        repository.saveInbox(InboxMessage.unread(
                        1003L,
                        1L,
                        7003L,
                        RecipientType.CUSTOMER,
                        "9001",
                        "其他客户未读",
                        "不应被当前客户标记",
                        "order",
                        "8003",
                        "{}",
                        firstCreatedAt.plusSeconds(2)
                )
                .markRead(firstCreatedAt.plusSeconds(3)));

        assertThat(service.countUnreadInbox(customerContext())).isEqualTo(2L);

        List<InboxMessage> updated = service.markAllInboxRead(new MarkAllInboxReadCommand(customerContext()));

        assertThat(updated)
                .hasSize(2)
                .extracting(InboxMessage::status)
                .containsOnly(InboxMessageStatus.READ);
        assertThat(service.countUnreadInbox(customerContext())).isZero();
        assertThat(repository.findInboxByRecipient(1L, RecipientType.CUSTOMER, "9001"))
                .singleElement()
                .extracting(InboxMessage::status)
                .isEqualTo(InboxMessageStatus.READ);
    }

    @Test void eventAndActionReevaluateCurrentRulesWhenPublicationWinsBeforeAdmissionLock() {
        for (String kind : List.of("EVENT", "ACTION")) for (String change : List.of("TARGET", "CONDITION", "PRIORITY", "DISABLE")) {
            class RacingRepository extends InMemoryNotificationRepository {
                Runnable afterRead;
                @Override public List<MessageEventRule> findEnabledEventRules(Long app, Long tenant, MessageTriggerKey trigger) {
                    var observed = super.findEnabledEventRules(app, tenant, trigger);
                    var action = afterRead; afterRead = null;
                    if (action != null) action.run();
                    return observed;
                }
            }
            var repository = new RacingRepository();
            var dispatch = org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class);
            var ids = new AtomicLong(1000L);
            var validator = new MessageRuleValidator(workflowEventCatalog(), workflowActionCatalog(), repository,
                    new TemplateVariableSchemaParser(), recipientStrategyCatalog(), new RecipientStrategyConfigValidator(),
                    new NotificationContextEnricherCatalog(List.of()), new MessageTemplateRouteStrategyCatalog(List.of()),
                    org.mockito.Mockito.mock(io.saasforge.notification.port.NotificationDeliveryTargetCatalog.class));
            var service = new NotificationApplicationService(repository, new NotificationRuleCatalog(repository), validator,
                    new SimpleMessageTemplateRenderer(), List.of(new RecordingChannel(MessageChannel.INBOX)), dispatch,
                    recipientStrategyCatalog(), new RecipientStrategyBindingJsonCodec(), new RecipientChannelPlanner(),
                    ids::incrementAndGet, clock, io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.create(repository, clock));
            var template = service.publishTemplate(new PublishMessageTemplateCommand(adminContext(), MetadataScope.TENANT,
                    service.createTemplate(new CreateMessageTemplateCommand(adminContext(), MetadataScope.TENANT, "race-template", "Race", MessageChannel.INBOX,
                            MessageType.TRANSACTIONAL, "en", 1, "Race", "Race notice", null, "{}", "{}")).id()));
            var key = "ACTION".equals(kind) ? MessageTriggerKey.action("workflow.node.submit", ActionOutcome.SUCCEEDED, 1) : MessageTriggerKey.event("workflow.node-opened", 1);
            var bindings = List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true));
            var recipients = fixedRecipients(RecipientType.CUSTOMER, "5001", MessageChannel.INBOX);
            var fallback = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service,
                    new CreateMessageEventRuleCommand(adminContext(), MetadataScope.TENANT, "race-fallback", "Fallback", key, "workflow_node", "workflow-1", bindings, recipients, List.of(), 10, 0, "fallback-jobs"));
            var primary = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service,
                    new CreateMessageEventRuleCommand(adminContext(), MetadataScope.TENANT, "race-primary", "Primary", key, "workflow_node", "workflow-1", bindings, recipients, List.of(), 100, 0, "old-jobs"));
            repository.afterRead = () -> {
                if (change.equals("DISABLE")) {
                    service.disableEventRule(new DisableMessageEventRuleCommand(adminContext(), MetadataScope.TENANT, primary.id()));
                } else {
                    var head = service.eventRulePublication(adminContext(), primary);
                    service.updateEventRule(new UpdateMessageEventRuleCommand(adminContext(), MetadataScope.TENANT, primary.id(), "Updated", key,
                            "workflow_node", change.equals("CONDITION") ? "workflow-2" : "workflow-1", bindings, recipients, List.of(), change.equals("PRIORITY") ? 0 : 100, 0, head.versionNo(), "new-jobs"));
                    head = service.eventRulePublication(adminContext(), primary);
                    service.publishEventRule(adminContext(), primary.id(), primary.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString());
                }
            };
            var resolver = (io.saasforge.security.AppContextResolver) app -> adminContext().appContext();
            var context = io.saasforge.event.model.StandardEventContext.from(adminContext()).toEventContext();
            var payload = kind.equals("EVENT")
                    ? Map.<String,Object>of("bizType", "workflow_node", "bizId", "workflow-1", "nodeName", "Start")
                    : Map.<String,Object>of("bizType", "workflow_node", "bizId", "workflow-1");
            if (kind.equals("EVENT")) {
                var listener = new io.saasforge.notification.adapter.messaging.NotificationEventListener(service, workflowEventCatalog(), resolver);
                var publisher = new io.saasforge.event.publisher.DefaultEventPublisher(List.of(listener), (name, event) -> {}, (name, event) -> {}, () -> "race-event", clock);
                publisher.publish(new io.saasforge.event.model.DomainEvent() {
                    @Override public String eventType() { return key.code(); }
                    @Override public String aggregateType() { return "workflow_node"; }
                    @Override public String aggregateId() { return "workflow-1"; }
                    @Override public Map<String,Object> payload() { return payload; }
                }, context);
            } else {
                var listener = new io.saasforge.notification.adapter.messaging.NotificationActionTriggerListener(service, workflowActionCatalog(), resolver);
                var publisher = new io.saasforge.event.action.DefaultActionTriggerPublisher(workflowActionCatalog(), List.of(listener), () -> "race-action", clock);
                publisher.publishSucceeded(key.code(), 1, "workflow_node", "workflow-1", payload, context);
            }
            assertThat(repository.requestCount()).as(kind + "/" + change + " must be admitted after concurrent publication").isEqualTo(1);
            var captured = org.mockito.ArgumentCaptor.forClass(MessageDelivery.class);
            String expectedTarget = change.equals("TARGET") ? "new-jobs" : "fallback-jobs";
            org.mockito.Mockito.verify(dispatch).schedule(org.mockito.ArgumentMatchers.any(), captured.capture(), org.mockito.ArgumentMatchers.eq(expectedTarget));
            var request = repository.findRequestById(1L, 1L, captured.getValue().requestId()).orElseThrow();
            var selected = change.equals("TARGET") ? primary : fallback;
            assertThat(request.ruleId()).isEqualTo(selected.id());
            assertThat(request.ruleRevisionId()).isEqualTo(service.eventRulePublication(adminContext(), selected).publishedRevisionId());
            assertThat(request.createdByType()).isEqualTo("SYSTEM");
            assertThat(request.createdById()).isNull();
        }
    }

    @Test void publishedRuleTargetAndRevisionAreCapturedWhileDraftsDoNotRerouteEvents() {
        var repository = new InMemoryNotificationRepository();
        var dispatch = org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class);
        var service = newService(repository,List.of(new RecordingChannel(MessageChannel.INBOX)),dispatch);
        var template = service.publishTemplate(new PublishMessageTemplateCommand(adminContext(),MetadataScope.TENANT,
                service.createTemplate(templateCommand("mq-rule-template")).id()));
        var bindings = List.of(new TemplateBinding(MessageChannel.INBOX,template.templateCode(),true));
        var recipients = fixedRecipients(RecipientType.CUSTOMER,"5001",MessageChannel.INBOX);
        var published = io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.createPublished(service,
                new CreateMessageEventRuleCommand(adminContext(),MetadataScope.TENANT,"mq-rule","MQ rule",MessageTriggerKey.event("workflow.node-opened",1),
                        "workflow_node","workflow-1",bindings,recipients,List.of(),100,0,"rocket-jobs"));
        var revision = service.eventRulePublication(adminContext(),published).publishedRevisionId();
        var first = service.createFromTrigger(new CreateNotificationFromTriggerCommand(adminContext(),"mq-event-1",published.triggerKey(),"workflow_node","workflow-1",Map.of("nodeName","Start","mqBindingCode","forged-jobs"))).requestResult();
        assertThat(first.request().mqBindingCode()).isEqualTo("rocket-jobs");
        assertThat(first.request().ruleRevisionId()).isEqualTo(revision);
        org.mockito.Mockito.verify(dispatch).schedule(org.mockito.ArgumentMatchers.eq(adminContext()),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq("rocket-jobs"));
        var head = service.eventRulePublication(adminContext(),published);
        service.updateEventRule(new UpdateMessageEventRuleCommand(adminContext(),MetadataScope.TENANT,published.id(),"New draft",published.triggerKey(),"workflow_node","workflow-1",bindings,recipients,List.of(),100,0,head.versionNo(),"kafka-jobs"));
        var beforePublish = service.createFromTrigger(new CreateNotificationFromTriggerCommand(adminContext(),"mq-event-2",published.triggerKey(),"workflow_node","workflow-1",Map.of("nodeName","Start"))).requestResult();
        assertThat(beforePublish.request().mqBindingCode()).isEqualTo("rocket-jobs");
        assertThat(beforePublish.request().ruleRevisionId()).isEqualTo(revision);
        head = service.eventRulePublication(adminContext(),published);
        service.publishEventRule(adminContext(),published.id(),published.tenantId(),head.draftRevisionId(),head.draftRevisionId().toString());
        var afterPublish = service.createFromTrigger(new CreateNotificationFromTriggerCommand(adminContext(),"mq-event-3",published.triggerKey(),"workflow_node","workflow-1",Map.of("nodeName","Start"))).requestResult();
        assertThat(afterPublish.request().mqBindingCode()).isEqualTo("kafka-jobs");
        assertThat(afterPublish.request().ruleRevisionId()).isNotEqualTo(revision);
        assertThat(repository.findRequestById(1L,1L,first.request().id()).orElseThrow().mqBindingCode()).isEqualTo("rocket-jobs");
    }

    private NotificationApplicationService newService(
            InMemoryNotificationRepository repository,
            List<MessageChannelPort> channelPorts
    ) {
        return newService(repository, channelPorts, org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class));
    }

    private NotificationApplicationService newService(
            InMemoryNotificationRepository repository,
            List<MessageChannelPort> channelPorts,
            MessageDeliveryDispatchPort dispatchPort
    ) {
        return newService(
                repository,
                new NotificationRuleCatalog(repository),
                channelPorts,
                dispatchPort
        );
    }

    private NotificationApplicationService newService(
            InMemoryNotificationRepository repository,
            List<MessageChannelPort> channelPorts,
            EmailAttachmentFilePort filePort
    ) {
        AtomicLong ids = new AtomicLong(1000L);
        SimpleMessageTemplateRenderer renderer = new SimpleMessageTemplateRenderer();
        EmailTemplateInputResolver emailResolver = new EmailTemplateInputResolver(
                repository,
                renderer,
                new EmailTemplateConfigurationParser(),
                filePort,
                new EmailHtmlSanitizer(),
                new EmailChannelPayloadCodec()
        );
        var publicationCatalog3 = new NotificationRuleCatalog(repository);
        return new NotificationApplicationService(
                repository,
                publicationCatalog3,
                testRuleValidator(repository),
                renderer,
                emailResolver,
                channelPorts,
                org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class),
                recipientStrategyCatalog(),
                new RecipientStrategyBindingJsonCodec(),
                new RecipientChannelPlanner(),
                ids::incrementAndGet,
                clock,
                io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.create(repository, clock)
        );
    }

    private NotificationApplicationService newService(
            InMemoryNotificationRepository repository,
            List<MessageChannelPort> channelPorts,
            MessageRecipientStrategyCatalog recipientStrategyCatalog
    ) {
        return newService(repository, channelPorts, recipientStrategyCatalog, new NotificationContextEnricherCatalog(List.of()));
    }

    private NotificationApplicationService newService(
            InMemoryNotificationRepository repository,
            List<MessageChannelPort> channelPorts,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            NotificationContextEnricherCatalog contextEnricherCatalog
    ) {
        AtomicLong ids = new AtomicLong(1000L);
        var publicationCatalog4 = new NotificationRuleCatalog(repository);
        return new NotificationApplicationService(
                repository,
                publicationCatalog4,
                testRuleValidator(repository, recipientStrategyCatalog, contextEnricherCatalog),
                new SimpleMessageTemplateRenderer(),
                channelPorts,
                org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class),
                recipientStrategyCatalog,
                new RecipientStrategyBindingJsonCodec(),
                new NotificationContextEnrichmentJsonCodec(),
                contextEnricherCatalog,
                new RecipientChannelPlanner(),
                ids::incrementAndGet,
                clock,
                io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.create(repository, clock)
        );
    }

    private NotificationApplicationService newService(
            InMemoryNotificationRepository repository,
            List<MessageChannelPort> channelPorts,
            MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog
    ) {
        AtomicLong ids = new AtomicLong(1000L);
        MessageRecipientStrategyCatalog recipientStrategyCatalog = recipientStrategyCatalog();
        var publicationCatalog5 = new NotificationRuleCatalog(repository);
        return new NotificationApplicationService(
                repository,
                publicationCatalog5,
                testRuleValidator(repository, recipientStrategyCatalog, templateRouteStrategyCatalog),
                new SimpleMessageTemplateRenderer(),
                channelPorts,
                org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class),
                recipientStrategyCatalog,
                new RecipientStrategyBindingJsonCodec(),
                new NotificationContextEnrichmentJsonCodec(),
                new NotificationContextEnricherCatalog(List.of()),
                new RecipientChannelPlanner(),
                templateRouteStrategyCatalog,
                ids::incrementAndGet,
                clock,
                io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.create(repository, clock)
        );
    }

    private NotificationApplicationService newService(
            InMemoryNotificationRepository repository,
            NotificationRuleCatalog ruleCatalog,
            List<MessageChannelPort> channelPorts,
            MessageDeliveryDispatchPort dispatchPort
    ) {
        return newService(repository,ruleCatalog,channelPorts,dispatchPort,clock);
    }

    private NotificationApplicationService newService(
            InMemoryNotificationRepository repository,
            NotificationRuleCatalog ruleCatalog,
            List<MessageChannelPort> channelPorts,
            MessageDeliveryDispatchPort dispatchPort,
            Clock serviceClock
    ) {
        AtomicLong ids = new AtomicLong(1000L);
        return new NotificationApplicationService(
                repository,
                ruleCatalog,
                testRuleValidator(repository),
                new SimpleMessageTemplateRenderer(),
                new EmailTemplateInputResolver(repository, new SimpleMessageTemplateRenderer(), new EmailTemplateConfigurationParser(),
                        org.mockito.Mockito.mock(EmailAttachmentFilePort.class), new EmailHtmlSanitizer(), new EmailChannelPayloadCodec()),
                channelPorts,
                dispatchPort,
                recipientStrategyCatalog(),
                new RecipientStrategyBindingJsonCodec(),
                new NotificationContextEnrichmentJsonCodec(),
                new NotificationContextEnricherCatalog(List.of()),
                new RecipientChannelPlanner(),
                new MessageTemplateRouteStrategyCatalog(List.of()),
                ids::incrementAndGet,
                serviceClock,
                io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.create(repository, serviceClock),
                new NotificationSecretCodec(new io.saasforge.security.crypto.AesGcmCredentialCipher(
                        Map.of("test", new byte[32]), "test", new java.security.SecureRandom()))
        );
    }

    private static CreateMessageTemplateCommand templateCommand() {
        return templateCommand("workflow_node_opened");
    }

    private static CreateMessageTemplateCommand templateCommand(String templateCode) {
        return templateCommand(adminContext(), templateCode);
    }

    private static CreateMessageTemplateCommand templateCommand(SecurityContext context, String templateCode) {
        return new CreateMessageTemplateCommand(
                context, io.saasforge.metadata.MetadataScope.TENANT,
                templateCode,
                "流程节点打开",
                MessageChannel.INBOX,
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

    private static CreateMessageTemplateCommand emailTemplateCommand(String templateCode) {
        return new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                templateCode,
                "邮件通知",
                MessageChannel.EMAIL,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "通知",
                "请处理 {{nodeName}}",
                null,
                "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                "{}"
        );
    }

    private static CreateMessageTemplateCommand smsTemplateCommand(String templateCode) {
        return new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                templateCode,
                "短信通知",
                MessageChannel.SMS,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                null,
                "请处理 {{nodeName}}",
                "sms-template",
                "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                "{\"providerParameterKeys\":[\"nodeName\"]}"
        );
    }

    private static CreateMessageTemplateCommand dingTalkTemplateCommand(String templateCode) {
        return dingTalkTemplateCommand(adminContext(), templateCode);
    }

    private static CreateMessageTemplateCommand dingTalkTemplateCommand(SecurityContext context, String templateCode) {
        return new CreateMessageTemplateCommand(
                context, io.saasforge.metadata.MetadataScope.TENANT,
                templateCode,
                "钉钉付款提醒",
                MessageChannel.DINGTALK,
                MessageType.OPERATIONS,
                "zh-HK",
                1,
                "付款成功 {{paymentNo}}",
                "订单 {{paymentNo}} 已付款",
                null,
                "{\"paymentNo\":{\"type\":\"string\",\"required\":true}}",
                "{}"
        );
    }

    private static MessageChannelAccount emailAccount(String configPayload) {
        Instant now = Instant.parse("2026-08-02T00:00:00Z");
        return new MessageChannelAccount(
                9101L,
                1L,
                1L,
                MessageChannel.EMAIL,
                "email",
                "email",
                "Platform Console",
                "notice@example.com",
                0,
                MessageChannelAccountStatus.ENABLED,
                configPayload,
                "property:test",
                null,
                null,
                null,
                null,
                now,
                now,
                0L
        );
    }

    private static MessageChannelAccount dingTalkAccount(
            Long id,
            String providerCode,
            String accountName,
            MessageChannelAccountStatus status
    ) {
        return dingTalkAccount(id, adminContext(), providerCode, accountName, status);
    }

    private static MessageChannelAccount dingTalkAccount(
            Long id,
            SecurityContext context,
            String providerCode,
            String accountName,
            MessageChannelAccountStatus status
    ) {
        Instant now = Instant.parse("2026-08-04T00:00:00Z");
        return new MessageChannelAccount(
                id,
                context.appId(),
                context.tenantId(),
                MessageChannel.DINGTALK,
                providerCode,
                accountName,
                "运营机器人",
                null,
                0,
                status,
                "{\"robotName\":\"运营机器人\",\"atAll\":false}",
                null,
                "ciphertext-" + providerCode,
                "test-key",
                null,
                null,
                now,
                now,
                0L
        );
    }

    private static CreateMessageEventRuleCommand emptyRuleCommand(String ruleCode) {
        return new CreateMessageEventRuleCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                ruleCode,
                "空绑定规则",
                MessageTriggerKey.event("workflow.node-opened", 1),
                null,
                null,
                List.of(),
                List.of(),
                0
        );
    }

    private static MessageEventRule routeRule(
            Long id,
            MessageTriggerKey triggerKey,
            int priority,
            String templateCode,
            String recipientId
    ) {
        return MessageEventRule.enabled(
                id,
                1L,
                1L,
                "route-rule-" + id,
                "Route rule " + id,
                triggerKey,
                priority,
                "{\"bizType\":\"workflow_node\",\"bizId\":\"workflow-1\"}",
                "[{\"strategyType\":\"FIXED_RECIPIENTS\",\"channels\":[\"INBOX\"],\"required\":true,\"configPayload\":{\"recipients\":[{\"recipientType\":\"CUSTOMER\",\"recipientId\":\""
                        + recipientId + "\",\"channels\":[\"INBOX\"]}]}}]",
                "[{\"channel\":\"INBOX\",\"templateCode\":\"" + templateCode
                        + "\",\"required\":true}]",
                "{}",
                "{}",
                "workflow_node",
                "workflow-1",
                1001L,
                Instant.parse("2026-07-09T00:00:00Z")
        );
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Map<String, String> unsafeVariables(Object key, Object value) {
        Map variables = Map.of(key, value);
        return variables;
    }

    private static List<RecipientStrategyBinding> fixedRecipients(
            RecipientType recipientType,
            String recipientId,
            MessageChannel channel
    ) {
        return fixedRecipients(recipientType, recipientId, null, null, channel);
    }

    private static MessageRecipientStrategyCatalog recipientStrategyCatalog() {
        return new MessageRecipientStrategyCatalog(List.of(new FixedRecipientsStrategyResolver()));
    }

    private static MessageTemplateRouteStrategyCatalog smsRegionRouteStrategyCatalog() {
        return new MessageTemplateRouteStrategyCatalog(List.of(new SmsRegionTemplateRouteStrategyResolver(
                List.of(),
                new DefaultSmsPhoneRegionClassifier()
        )));
    }

    private static MessageRecipientStrategyResolverPort failingRequiredStrategyResolver() {
        return new MessageRecipientStrategyResolverPort() {
            @Override
            public MessageRecipientStrategyDefinition definition() {
                return new MessageRecipientStrategyDefinition(
                        "FAILING_REQUIRED",
                        "失败策略",
                        "用于策略失败测试",
                        "notification",
                        List.of(MessageChannel.INBOX),
                        List.of(MessageChannel.INBOX),
                        Map.of("type", "object"),
                        false
                );
            }

            @Override
            public io.saasforge.notification.application.recipient.RecipientStrategyResolution resolve(
                    io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand command
            ) {
                throw new IllegalStateException("resolver unavailable");
            }
        };
    }

    private static MessageRecipientStrategyResolverPort emptyRequiredStrategyResolver() {
        return strategyResolver("EMPTY_REQUIRED", command -> new io.saasforge.notification.application.recipient.RecipientStrategyResolution(
                List.of(),
                new io.saasforge.notification.application.recipient.RecipientStrategyResolutionSummary(
                        "EMPTY_REQUIRED",
                        command.requestedChannels(),
                        0,
                        io.saasforge.notification.application.recipient.RecipientStrategyResolutionStatus.EMPTY,
                        null,
                        null
                )
        ));
    }

    private static MessageRecipientStrategyResolverPort ineligibleRequiredStrategyResolver() {
        return strategyResolver("INELIGIBLE_REQUIRED", command -> new io.saasforge.notification.application.recipient.RecipientStrategyResolution(
                List.of(new io.saasforge.notification.application.recipient.ResolvedMessageRecipient(
                        RecipientType.EMAIL_ADDRESS,
                        "email-hash",
                        "email-hash",
                        "masked-address",
                        List.of(MessageChannel.EMAIL),
                        "INELIGIBLE_REQUIRED"
                )),
                new io.saasforge.notification.application.recipient.RecipientStrategyResolutionSummary(
                        "INELIGIBLE_REQUIRED",
                        command.requestedChannels(),
                        1,
                        io.saasforge.notification.application.recipient.RecipientStrategyResolutionStatus.RESOLVED,
                        null,
                        null
                )
        ));
    }

    private static MessageRecipientStrategyResolverPort strategyResolver(
            String strategyType,
            java.util.function.Function<io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand,
                    io.saasforge.notification.application.recipient.RecipientStrategyResolution> resolution
    ) {
        return new MessageRecipientStrategyResolverPort() {
            @Override
            public MessageRecipientStrategyDefinition definition() {
                return new MessageRecipientStrategyDefinition(
                        strategyType,
                        strategyType,
                        "strategy test fixture",
                        "notification",
                        List.of(MessageChannel.INBOX),
                        List.of(MessageChannel.INBOX),
                        Map.of("type", "object"),
                        false
                );
            }

            @Override
            public io.saasforge.notification.application.recipient.RecipientStrategyResolution resolve(
                    io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand command
            ) {
                return resolution.apply(command);
            }
        };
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

    private static MessageTemplate publishSmsTemplate(
            NotificationApplicationService service,
            String providerTemplateId,
            String configPayload
    ) {
        return publishSmsTemplate(service, "payment_reminder_sms", "请查看付款提醒", providerTemplateId, configPayload);
    }

    private static MessageTemplate publishSmsTemplate(
            NotificationApplicationService service,
            String templateCode,
            String bodyTemplate,
            String providerTemplateId,
            String configPayload
    ) {
        return publishSmsTemplate(
                service,
                templateCode,
                bodyTemplate,
                providerTemplateId,
                configPayload,
                MessageType.TRANSACTIONAL
        );
    }

    private static MessageTemplate publishSmsTemplate(
            NotificationApplicationService service,
            String templateCode,
            String bodyTemplate,
            String providerTemplateId,
            String configPayload,
            MessageType messageType
    ) {
        MessageTemplate draft = service.createTemplate(new CreateMessageTemplateCommand(
                adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                templateCode,
                "付款提醒短信",
                MessageChannel.SMS,
                messageType,
                "zh-HK",
                1,
                null,
                bodyTemplate,
                providerTemplateId,
                "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                configPayload
        ));
        return service.publishTemplate(new PublishMessageTemplateCommand(adminContext(), io.saasforge.metadata.MetadataScope.TENANT, draft.id()));
    }

    private static TemplateBinding smsRegionBinding(String mainlandTemplateCode, String hongKongTemplateCode) {
        return new TemplateBinding(
                MessageChannel.SMS,
                mainlandTemplateCode,
                true,
                new TemplateRouteStrategyBinding("SMS_REGION", true, Map.of()),
                List.of(
                        new TemplateRouteBinding("MAINLAND_CN", mainlandTemplateCode),
                        new TemplateRouteBinding("HONG_KONG", hongKongTemplateCode)
                ),
                TemplateRouteFallbackPolicy.FAIL
        );
    }

    private static SendManualNotificationCommand command(MessageTemplate template, Map<String, String> variables) {
        return new SendManualNotificationCommand(
                adminContext(),
                MessageType.TRANSACTIONAL,
                "bill",
                "bill-1",
                variables,
                List.of(new TemplateBinding(MessageChannel.SMS, template.templateCode(), true)),
                fixedRecipients(RecipientType.PHONE_NUMBER, null, PHONE_HASH, "852****1234", MessageChannel.SMS),
                "manual-sms-template",
                0
        );
    }

    private static SendManualNotificationCommand manualInboxCommand(
            MessageTemplate template,
            String idempotencyKey,
            String recipientId
    ) {
        return manualInboxCommand(adminContext(), template, idempotencyKey, recipientId);
    }

    private static SendManualNotificationCommand manualInboxCommand(
            SecurityContext context, MessageTemplate template, String idempotencyKey, String recipientId
    ) {
        return new SendManualNotificationCommand(
                context,
                MessageType.TRANSACTIONAL,
                "workflow_node",
                "workflow-1",
                Map.of("nodeName", "KYC"),
                List.of(new TemplateBinding(MessageChannel.INBOX, template.templateCode(), true)),
                fixedRecipients(RecipientType.CUSTOMER, recipientId, MessageChannel.INBOX),
                idempotencyKey,
                0
        );
    }

    private static SecurityContext adminContext() {
        return adminContext(1L);
    }

    private static SecurityContext adminContext(Long appId) {
        return adminContext(appId, 1L);
    }

    private static SecurityContext adminContext(Long appId, Long tenantId) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant " + tenantId, 1L),
                Long.valueOf(1L).equals(appId)
                        ? new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L)
                        : new io.saasforge.security.AppContext(appId, "app-b", "Secondary App", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "trace-test"
        );
    }

    private static SecurityContext maintenanceContext(Long actorId) {
        SecurityContext original = adminContext();
        return new SecurityContext(original.tenantContext(), original.appContext(),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, actorId, "Maintainer", "INTERNAL"),
                original.roleCodes(), original.permissionCodes(), original.dataScopes(), original.traceId());
    }

    private static SecurityContext customerContext() {
        return new SecurityContext(
                tenantContext(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 5001L, "Customer", null),
                Set.of(),
                Set.of(),
                List.of(new SecurityDataScope("notification:inbox", DataScopeType.SELF, "5001")),
                "trace-test"
        );
    }

    private static SecurityContext tenant2AdminContext() {
        return new SecurityContext(
                new TenantContext(2L, "tenant-two", "CUSTOMER", "Tenant Two", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 2001L, "Tenant Two Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "trace-tenant-two"
        );
    }

    private static SecurityContext grantContext() {
        return new SecurityContext(
                tenantContext(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.GRANT, 2001L, "Grant", null),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-test"
        );
    }

    private static TenantContext tenantContext() {
        return new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L);
    }

    private static MessageRuleValidator testRuleValidator(InMemoryNotificationRepository repository) {
        return testRuleValidator(repository, recipientStrategyCatalog());
    }

    private static MessageRuleValidator testRuleValidator(
            InMemoryNotificationRepository repository,
            MessageRecipientStrategyCatalog recipientStrategyCatalog
    ) {
        return testRuleValidator(repository, recipientStrategyCatalog, new NotificationContextEnricherCatalog(List.of()));
    }

    private static MessageRuleValidator testRuleValidator(
            InMemoryNotificationRepository repository,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            NotificationContextEnricherCatalog contextEnricherCatalog
    ) {
        return testRuleValidator(
                repository,
                recipientStrategyCatalog,
                contextEnricherCatalog,
                new MessageTemplateRouteStrategyCatalog(List.of())
        );
    }

    private static MessageRuleValidator testRuleValidator(
            InMemoryNotificationRepository repository,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog
    ) {
        return testRuleValidator(
                repository,
                recipientStrategyCatalog,
                new NotificationContextEnricherCatalog(List.of()),
                templateRouteStrategyCatalog
        );
    }

    private static MessageRuleValidator testRuleValidator(
            InMemoryNotificationRepository repository,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            NotificationContextEnricherCatalog contextEnricherCatalog,
            MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog
    ) {
        return new MessageRuleValidator(
                workflowEventCatalog(),
                new DefaultActionCatalog(List.of()),
                repository,
                new TemplateVariableSchemaParser(),
                recipientStrategyCatalog,
                new RecipientStrategyConfigValidator(),
                contextEnricherCatalog,
                templateRouteStrategyCatalog, org.mockito.Mockito.mock(io.saasforge.notification.port.NotificationDeliveryTargetCatalog.class)
        );
    }

    private static NotificationContextEnricherPort workflowSummaryEnricher() {
        return new NotificationContextEnricherPort() {
            @Override
            public NotificationContextEnrichmentDefinition definition() {
                return new NotificationContextEnrichmentDefinition(
                        "WORKFLOW_SUMMARY",
                        "流程摘要",
                        "流程关联摘要",
                        "workflow",
                        List.of("workflow.node-opened"),
                        List.of("bizId"),
                        List.of(new NotificationContextEnrichmentVariable(
                                "customerName",
                                EventFieldType.STRING,
                                true,
                                "客户展示名称"
                        ))
                );
            }

            @Override
            public Map<String, String> enrich(NotificationContextEnrichmentContext context) {
                return Map.of("customerName", "Acme");
            }
        };
    }

    private static DefaultEventCatalog workflowEventCatalog() {
        EventDefinitionProvider workflowProvider = new EventDefinitionProvider() {
            @Override
            public String sourceModule() {
                return "workflow";
            }

            @Override
            public String providerId() {
                return "notification-service-test-events";
            }

            @Override
            public Collection<EventDefinition> definitions() {
                return List.of(new EventDefinition(
                        "workflow.node-opened",
                        "流程节点打开",
                        "流程节点打开事件",
                        "workflow",
                        "workflow_node",
                        1,
                        true,
                        workflowFields(true)
                ));
            }
        };
        EventDefinitionProvider partnerProvider = new EventDefinitionProvider() {
            @Override
            public String sourceModule() {
                return "partner";
            }

            @Override
            public String providerId() {
                return "notification-service-test-partner-events";
            }

            @Override
            public Collection<EventDefinition> definitions() {
                return List.of(new EventDefinition(
                        "partner.channel-onboarding.sign-rejected",
                        "渠道入驻签署拒绝",
                        "渠道入驻签署拒绝事件",
                        "partner",
                        "channel_onboarding_application",
                        1,
                        true,
                        workflowFields(true)
                ));
            }
        };
        return new DefaultEventCatalog(List.of(workflowProvider, partnerProvider));
    }

    private static DefaultActionCatalog workflowActionCatalog() {
        ActionDefinitionProvider provider = new ActionDefinitionProvider() {
            @Override
            public String sourceModule() {
                return "workflow";
            }

            @Override
            public String providerId() {
                return "notification-service-test-actions";
            }

            @Override
            public Collection<ActionDefinition> definitions() {
                return List.of(new ActionDefinition(
                        "workflow.node.submit",
                        "提交流程节点",
                        "流程节点提交成功",
                        "workflow",
                        ActionOutcome.SUCCEEDED,
                        1,
                        true,
                        workflowFields(false)
                ));
            }
        };
        return new DefaultActionCatalog(List.of(provider));
    }

    private static Map<String, EventFieldDefinition> workflowFields(boolean includeNodeName) {
        Map<String, EventFieldDefinition> fields = new LinkedHashMap<>();
        if (includeNodeName) {
            fields.put("nodeName", field("nodeName", true, false, true));
        }
        fields.put("orderId", field("orderId", false, false, true));
        fields.put("bizType", field("bizType", true, true, false));
        fields.put("bizId", field("bizId", true, true, false));
        return fields;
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
        private final String providerCode;
        private final String actualProviderCode;
        private final SendMessageResult nextResult;
        private final List<SendMessageCommand> sent = new ArrayList<>();

        private RecordingChannel(MessageChannel channel) {
            this(channel, null, null);
        }

        private RecordingChannel(MessageChannel channel, SendMessageResult nextResult) {
            this.channel = channel;
            this.providerCode = null;
            this.actualProviderCode = null;
            this.nextResult = nextResult;
        }

        private RecordingChannel(MessageChannel channel, String providerCode, String actualProviderCode) {
            this.channel = channel;
            this.providerCode = providerCode;
            this.actualProviderCode = actualProviderCode;
            this.nextResult = null;
        }

        @Override
        public MessageChannel channel() {
            return channel;
        }

        @Override
        public String providerCode() {
            return providerCode == null ? MessageChannelPort.super.providerCode() : providerCode;
        }

        @Override
        public SendMessageResult send(SendMessageCommand command) {
            sent.add(command);
            if (nextResult != null) {
                return nextResult;
            }
            return new SendMessageResult(
                    true,
                    "provider-" + command.deliveryId(),
                    "ACCEPTED",
                    null,
                    null,
                    actualProviderCode
            );
        }
    }

    private static final class RecordingAttachmentFilePort implements EmailAttachmentFilePort {

        private final Map<String, EmailAttachmentDescriptor> descriptors = new LinkedHashMap<>();

        @Override
        public EmailAttachmentDescriptor describe(
                io.saasforge.notification.port.EmailAttachmentAccess access,
                EmailAttachmentFileReference reference,
                String bizType,
                String bizId,
                String bizRole
        ) {
            Long sourceAppId = access.sourceAppId();
            Long tenantId = access.tenantId();
            EmailAttachmentDescriptor descriptor = descriptors.get(reference.value());
            if (descriptor == null) {
                throw new IllegalArgumentException("file not found: " + reference.value());
            }
            return descriptor;
        }

        @Override
        public EmailAttachmentContent read(
                io.saasforge.notification.port.EmailAttachmentAccess.Delivery access,
                String fileCode,
                String bizType,
                String bizId,
                String bizRole,
                Set<String> allowedContentTypes
        ) {
            Long sourceAppId = access.sourceAppId();
            Long tenantId = access.tenantId();
            throw new UnsupportedOperationException("read is not used in this test");
        }
    }

    private static final class FailingAttachmentFilePort implements EmailAttachmentFilePort {

        @Override
        public EmailAttachmentDescriptor describe(
                io.saasforge.notification.port.EmailAttachmentAccess access,
                EmailAttachmentFileReference reference,
                String bizType,
                String bizId,
                String bizRole
        ) {
            Long sourceAppId = access.sourceAppId();
            Long tenantId = access.tenantId();
            throw new IllegalArgumentException("inline image is unavailable");
        }

        @Override
        public EmailAttachmentContent read(
                io.saasforge.notification.port.EmailAttachmentAccess.Delivery access,
                String fileCode,
                String bizType,
                String bizId,
                String bizRole,
                Set<String> allowedContentTypes
        ) {
            Long sourceAppId = access.sourceAppId();
            Long tenantId = access.tenantId();
            throw new UnsupportedOperationException("read is not used in this test");
        }
    }

    private static final class FailingRuleSaveRepository extends InMemoryNotificationRepository {

        @Override
        public void saveEventRule(MessageEventRule rule) {
            throw new IllegalStateException("database unavailable");
        }
    }
}
