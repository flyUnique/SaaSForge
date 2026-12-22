package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.event.action.ActionOutcome;
import io.saasforge.notification.domain.InboxMessage;
import io.saasforge.notification.domain.InboxMessageStatus;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageRequestSource;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageTriggerKind;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class NotificationEntityConverterTest {

    private final NotificationEntityConverter converter = new NotificationEntityConverter();

    @Test
    void refusesPersistedConfigurationsWithUnknownActorsOrVersions() {
        Instant now = Instant.parse("2026-10-01T00:00:00Z");
        MessageTemplate draft = MessageTemplate.draft(1001L, 1L, null, "audit", "Audit", MessageChannel.INBOX,
                MessageType.TRANSACTIONAL, "en", 1, null, "Body", null, "{}", "{}", 2001L, now);
        MessageTemplateEntity template = converter.toTemplateEntity(draft);
        template.versionNo = null;
        assertThatThrownBy(() -> converter.toTemplateDomain(template)).hasMessageContaining("versionNo");
        template.versionNo = 0L;
        template.createdBy = null;
        assertThatThrownBy(() -> converter.toTemplateDomain(template)).hasMessageContaining("createdBy");
        MessageEventRule rule = MessageEventRule.enabled(1002L, 1L, null, "audit", "Audit",
                MessageTriggerKey.event("foundation.changed", 1), 0, "{}", "[]", "[]", "{}", "{}",
                null, null, 2001L, now);
        MessageEventRuleEntity entity = converter.toEventRuleEntity(rule);
        entity.versionNo = null;
        assertThatThrownBy(() -> converter.toEventRuleDomain(entity)).hasMessageContaining("versionNo");
        entity.versionNo = 0L;
        entity.updatedBy = 0L;
        assertThatThrownBy(() -> converter.toEventRuleDomain(entity)).hasMessageContaining("updatedBy");
    }

    @Test
    void convertsTemplateDeliveryRequestAndInbox() {
        Instant now = Instant.parse("2026-07-09T00:00:00Z");
        MessageTemplate template = MessageTemplate.draft(
                1001L,
                1L,
                1L,
                "workflow_node_opened",
                "流程节点打开",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                MessageContentFormat.MARKDOWN,
                "zh-HK",
                1,
                "待处理事项",
                "请处理 **{{nodeName}}**",
                null,
                "{\"nodeName\":{\"type\":\"string\",\"required\":true}}",
                "{}",
                1001L,
                now
        ).publish(
                1001L,
                now.plusSeconds(1)
        );
        MessageRequest request = MessageRequest.create(2001L, 1L, 1L, MessageRequestSource.EVENT, "evt-1", "payment.succeeded", 3001L, MessageType.TRANSACTIONAL, "workflow_node", "workflow-1", "payment.succeeded:evt-1", "{\"nodeName\":\"KYC\"}", "{\"recipients\":[],\"strategies\":[]}", "trace-1", "SYS_USER", 1001L, null, now);
        MessageDelivery delivery = MessageDelivery.pending(
                4001L, 1L, request.id(), MessageChannel.INBOX, template.id(), template.templateCode(),
                template.version(), template.contentFormat(), RecipientType.CUSTOMER, "5001", null, null,
                false, "待处理事项", "请处理 **KYC**", "{}", null, 0, now
        );
        MessageDelivery directDelivery = MessageDelivery.pending(
                4002L, 1L, request.id(), MessageChannel.EMAIL, template.id(), template.templateCode(),
                template.version(), template.contentFormat(), RecipientType.EMAIL_ADDRESS,
                "billing@example.com", null, "b***@example.com", true,
                "付款提醒", "请处理**付款**", "{}", null, 0, now
        );
        InboxMessage inbox = InboxMessage.unread(
                5001L, 1L, delivery.id(), RecipientType.CUSTOMER, "5001",
                "待处理事项", "请处理 **KYC**", MessageContentFormat.MARKDOWN,
                "workflow_node", "workflow-1", "{}", now
        ).markRead(now.plusSeconds(20));

        assertThat(converter.toTemplateDomain(converter.toTemplateEntity(template))).isEqualTo(template);
        assertThat(converter.toRequestDomain(converter.toRequestEntity(request))).isEqualTo(request);
        assertThat(converter.toDeliveryDomain(converter.toDeliveryEntity(delivery))).isEqualTo(delivery);
        assertThat(converter.toDeliveryDomain(converter.toDeliveryEntity(directDelivery))).isEqualTo(directDelivery);
        assertThat(converter.toInboxDomain(converter.toInboxEntity(inbox))).isEqualTo(inbox);
        assertThat(converter.toTemplateDomain(converter.toTemplateEntity(template)).contentFormat())
                .isEqualTo(MessageContentFormat.MARKDOWN);
        assertThat(converter.toDeliveryDomain(converter.toDeliveryEntity(delivery)).contentFormat())
                .isEqualTo(MessageContentFormat.MARKDOWN);
        assertThat(converter.toInboxDomain(converter.toInboxEntity(inbox)).contentFormat())
                .isEqualTo(MessageContentFormat.MARKDOWN);
        assertThat(converter.toInboxEntity(inbox).getStatus()).isEqualTo(InboxMessageStatus.READ.name());
    }

    @Test
    void roundTripsDeliveryChannelPayloadSnapshot() {
        Instant now = Instant.parse("2026-08-02T00:00:00Z");
        String payloadSnapshot = "{\"version\":1,\"email\":{\"contentType\":\"HTML\"}}";
        MessageDelivery delivery = MessageDelivery.pending(
                4003L,
                1L,
                2003L,
                MessageChannel.EMAIL,
                1003L,
                "kyc-approved-email",
                1,
                RecipientType.CUSTOMER,
                "5003",
                null,
                null,
                false,
                "KYC approved",
                "Hello Acme",
                payloadSnapshot,
                0,
                now
        );

        MessageDelivery restored = converter.toDeliveryDomain(converter.toDeliveryEntity(delivery));

        assertThat(restored.channelPayloadSnapshot()).isEqualTo(payloadSnapshot);
    }

    @Test
    void rejectsLegacyArrayRecipientSnapshotWhenRehydratingRequest() {
        Instant now = Instant.parse("2026-07-09T00:00:00Z");
        MessageRequest request = MessageRequest.create(2001L, 1L, 1L, MessageRequestSource.EVENT, "evt-1", "payment.succeeded", 3001L, MessageType.TRANSACTIONAL, "workflow_node", "workflow-1", "payment.succeeded:evt-1", "{\"nodeName\":\"KYC\"}", "{\"recipients\":[],\"strategies\":[]}", "trace-1", "SYS_USER", 1001L, null, now);
        MessageRequestEntity entity = converter.toRequestEntity(request);
        String legacyRecipientSnapshot = "[]";
        entity.recipientSnapshot = legacyRecipientSnapshot;

        assertThatThrownBy(() -> converter.toRequestDomain(entity))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("recipientSnapshot");
    }

    @Test
    void roundTripsEventRuleFields() {
        MessageEventRule rule = eventRule();

        assertThat(converter.toEventRuleDomain(converter.toEventRuleEntity(rule))).isEqualTo(rule);
    }

    @Test
    void roundTripsMessageChannelAccountFields() {
        MessageChannelAccount account = channelAccount(9101L, 1L);

        assertThat(converter.toChannelAccountDomain(converter.toChannelAccountEntity(account))).isEqualTo(account);
    }

    @Test
    void convertsEventRuleContextEnrichments() {
        Instant now = Instant.parse("2026-08-01T00:00:00Z");
        MessageEventRule rule = new MessageEventRule(
                1L,
                1L,
                10L,
                "rule",
                "Rule",
                MessageTriggerKind.EVENT,
                "kyc.approved",
                null,
                1,
                MessageEventRuleStatus.ENABLED,
                0,
                "{}",
                "[]",
                "[]",
                "[{\"enricherType\":\"KYC_REVIEW_SUMMARY\",\"idField\":\"kycRecordId\",\"variables\":[\"customerName\"]}]",
                "{}",
                "{}",
                "document_record",
                "9101",
                1001L,
                1001L,
                now,
                now,
                0L, null
        );

        MessageEventRuleEntity entity = converter.toEventRuleEntity(rule);
        MessageEventRule restored = converter.toEventRuleDomain(entity);

        assertThat(restored.contextEnrichments()).contains("KYC_REVIEW_SUMMARY");
    }

    @Test
    void roundTripsActionRuleFields() {
        MessageEventRule rule = actionRule();

        assertThat(converter.toEventRuleDomain(converter.toEventRuleEntity(rule)).triggerKey())
                .isEqualTo(rule.triggerKey());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void queriesEventRulesByCompleteTriggerKeyWithNullOutcome() {
        MessageEventRuleMapper eventRuleMapper = mock(MessageEventRuleMapper.class);
        MybatisPlusNotificationRepository repository = repository(eventRuleMapper);
        ArgumentCaptor<QueryWrapper<MessageEventRuleEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);

        repository.findEnabledEventRules(1L, 1L, MessageTriggerKey.event("payment.succeeded", 1));

        verify(eventRuleMapper).selectRuntimeRows(queryCaptor.capture());
        QueryWrapper<MessageEventRuleEntity> query = queryCaptor.getValue();
        assertThat(query.getSqlSegment())
                .contains("trigger_kind", "trigger_code", "trigger_schema_version", "trigger_outcome IS NULL")
                .contains("ORDER BY priority DESC");
        assertThat(query.getParamNameValuePairs().values())
                .contains(1L, 1L, "EVENT", "payment.succeeded", 1, "ENABLED")
                .doesNotContainNull();
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void queriesActionRulesByCompleteTriggerKeyWithSucceededOutcome() {
        MessageEventRuleMapper eventRuleMapper = mock(MessageEventRuleMapper.class);
        MybatisPlusNotificationRepository repository = repository(eventRuleMapper);
        ArgumentCaptor<QueryWrapper<MessageEventRuleEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);

        repository.findEnabledEventRules(
                1L,
                1L,
                MessageTriggerKey.action("workflow.node.submit", ActionOutcome.SUCCEEDED, 1)
        );

        verify(eventRuleMapper).selectRuntimeRows(queryCaptor.capture());
        QueryWrapper<MessageEventRuleEntity> query = queryCaptor.getValue();
        assertThat(query.getSqlSegment())
                .contains("trigger_kind", "trigger_code", "trigger_schema_version", "trigger_outcome")
                .doesNotContain("trigger_outcome IS NULL")
                .contains("ORDER BY priority DESC");
        assertThat(query.getParamNameValuePairs().values())
                .contains(1L, 1L, "ACTION", "workflow.node.submit", 1, "SUCCEEDED", "ENABLED");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void queriesEnabledChannelAccountByTenantChannelAndProvider() {
        MessageChannelAccountMapper accountMapper = mock(MessageChannelAccountMapper.class);
        MybatisPlusNotificationRepository repository = repository(accountMapper);
        ArgumentCaptor<QueryWrapper<MessageChannelAccountEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);

        repository.findEnabledChannelAccount(1L, 1L, MessageChannel.EMAIL, "smtp");

        verify(accountMapper).selectList(queryCaptor.capture());
        QueryWrapper<MessageChannelAccountEntity> query = queryCaptor.getValue();
        assertThat(query.getSqlSegment())
                .contains("app_id", "tenant_id", "channel", "provider_code", "status")
                .contains("ORDER BY priority DESC");
        assertThat(query.getParamNameValuePairs().values())
                .contains(1L, 1L, MessageChannel.EMAIL.name(), "smtp", MessageChannelAccountStatus.ENABLED.name());
    }

    private static MybatisPlusNotificationRepository repository(MessageEventRuleMapper eventRuleMapper) {
        return new MybatisPlusNotificationRepository(
                mock(MessageTemplateMapper.class),
                eventRuleMapper,
                mock(MessageRequestMapper.class),
                mock(MessageDeliveryMapper.class),
                mock(InboxMessageMapper.class),
                mock(MessageChannelAccountMapper.class)
        );
    }

    private static MybatisPlusNotificationRepository repository(MessageChannelAccountMapper accountMapper) {
        return new MybatisPlusNotificationRepository(
                mock(MessageTemplateMapper.class),
                mock(MessageEventRuleMapper.class),
                mock(MessageRequestMapper.class),
                mock(MessageDeliveryMapper.class),
                mock(InboxMessageMapper.class),
                accountMapper
        );
    }

    private static MessageEventRule eventRule() {
        return rule(MessageTriggerKey.event("payment.succeeded", 1));
    }

    private static MessageEventRule actionRule() {
        return rule(MessageTriggerKey.action("workflow.node.submit", ActionOutcome.SUCCEEDED, 1));
    }

    private static MessageEventRule rule(MessageTriggerKey triggerKey) {
        Instant now = Instant.parse("2026-07-09T00:00:00Z");
        return new MessageEventRule(
                3001L,
                1L,
                1L,
                "workflow-node-opened",
                "流程节点打开通知",
                triggerKey.kind(),
                triggerKey.code(),
                triggerKey.outcome(),
                triggerKey.schemaVersion(),
                MessageEventRuleStatus.ENABLED,
                0,
                "{}",
                "[CUSTOMER|5001||]",
                "[INBOX|workflow_node_opened|true]",
                "[]",
                "{\"rateLimitSeconds\":0}",
                "{}",
                "workflow_node",
                "workflow-1",
                1001L,
                1001L,
                now,
                now,
                0L, null
        );
    }

    private static MessageChannelAccount channelAccount(Long id, Long tenantId) {
        Instant now = Instant.parse("2026-08-02T00:00:00Z");
        return new MessageChannelAccount(
                id,
                1L,
                tenantId,
                MessageChannel.EMAIL,
                "smtp",
                "SMTP",
                "Platform Console",
                "notice@example.com",
                0,
                MessageChannelAccountStatus.ENABLED,
                "{\"defaultSignature\":{\"textTemplate\":\"Regards\"}}",
                "property:saasforge.notification.email",
                null,
                null,
                null,
                null,
                now,
                now,
                0L
        );
    }
}
