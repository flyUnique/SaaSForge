package io.saasforge.notification.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationDomainTest {

    @Test
    void messageTemplateAllowsNullTenantForSharedAppDefault() {
        MessageTemplate template = MessageTemplate.draft(
                91001L,
                1L,
                null,
                "verification_sms_code",
                "短信验证码",
                MessageChannel.SMS,
                MessageType.VERIFICATION,
                MessageContentFormat.PLAIN_TEXT,
                "zh-CN",
                1,
                null,
                "验证码 {{code}}",
                "SMS_151547785",
                "{\"code\":{\"type\":\"STRING\",\"required\":true}}",
                "{}",
                1001L,
                Instant.parse("2026-08-28T00:00:00Z")
        );

        assertThat(template.tenantId()).isNull();
    }

    @Test
    void messageEventRuleAllowsNullTenantForSharedAppDefault() {
        MessageEventRule rule = MessageEventRule.enabled(
                91002L,
                1L,
                null,
                "verification_sms_code_rule",
                "短信验证码规则",
                MessageTriggerKey.event("verification.sms-code-requested", 1),
                100,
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

        assertThat(rule.tenantId()).isNull();
    }

    @Test
    void multiChannelTemplateRejectsFormatUnsupportedByAnyChannel() {
        Instant now = Instant.parse("2026-08-08T00:00:00Z");

        assertThatThrownBy(() -> MessageTemplate.draft(
                1000L,
                1L,
                1L,
                "mixed_markdown",
                "Mixed markdown",
                List.of(MessageChannel.EMAIL, MessageChannel.SMS),
                MessageType.TRANSACTIONAL,
                MessageContentFormat.MARKDOWN,
                "zh-HK",
                1,
                "Title",
                "**Body**",
                null,
                "{}",
                "{}",
                1001L,
                now
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SMS");
    }

    @Test
    void publishedTemplateAndDeliveryLifecycleKeepImmutableSnapshots() {
        Instant now = Instant.parse("2026-07-09T00:00:00Z");
        MessageTemplate template = MessageTemplate.draft(
                1001L,
                1L,
                1L,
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
                "{}",
                1001L,
                now
        ).publish(
                1001L,
                now.plusSeconds(10)
        );

        assertThat(template.status()).isEqualTo(MessageTemplateStatus.PUBLISHED);
        assertThat(template.publishedAt()).isEqualTo(now.plusSeconds(10));

        MessageDelivery delivery = MessageDelivery.pending(
                2001L,
                1L,
                3001L,
                MessageChannel.INBOX,
                template.id(),
                template.templateCode(),
                template.version(),
                RecipientType.CUSTOMER,
                "5001",
                null,
                null,
                "待处理事项",
                "请处理 KYC",
                0,
                now
        );

        MessageDelivery sent = delivery.markSending(now.plusSeconds(20))
                .markSent("local-inbox", 4001L, "local-001", "ACCEPTED", now.plusSeconds(30));

        assertThat(sent.status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(sent.providerMessageId()).isEqualTo("local-001");
        assertThat(sent.bodySnapshot()).isEqualTo("请处理 KYC");
        assertThat(sent.attempts()).isEqualTo(1);
    }

    @Test
    void suppressesDeliveryWithReason() {
        Instant now = Instant.parse("2026-07-09T00:00:00Z");
        MessageDelivery delivery = MessageDelivery.pending(
                2002L,
                1L,
                3002L,
                MessageChannel.SMS,
                1002L,
                "payment_reminder",
                1,
                RecipientType.PHONE_NUMBER,
                null,
                "hash",
                "852****1234",
                null,
                "请查看付款提醒",
                0,
                now
        );

        MessageDelivery suppressed = delivery.markSuppressed(
                SuppressionReason.RATE_LIMITED,
                Map.of("scope", "template-recipient"),
                now.plusSeconds(5)
        );

        assertThat(suppressed.status()).isEqualTo(MessageDeliveryStatus.SUPPRESSED);
        assertThat(suppressed.providerErrorCode()).isEqualTo("RATE_LIMITED");
        assertThat(suppressed.providerErrorMessage()).contains("template-recipient");
    }

    @Test
    void deliveryLifecyclePreservesChannelPayloadSnapshot() {
        Instant now = Instant.parse("2026-08-02T00:00:00Z");
        String payloadSnapshot = "{\"version\":1,\"email\":{\"contentType\":\"HTML\"}}";
        MessageDelivery delivery = MessageDelivery.pending(
                2003L,
                1L,
                3003L,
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

        MessageDelivery sent = delivery.markSending(now.plusSeconds(1))
                .markSent("smtp", 9001L, "mail-001", "ACCEPTED", now.plusSeconds(2));
        MessageDelivery delivered = sent.markDelivered("DELIVERED", now.plusSeconds(3));

        assertThat(delivery.channelPayloadSnapshot()).isEqualTo(payloadSnapshot);
        assertThat(sent.channelPayloadSnapshot()).isEqualTo(payloadSnapshot);
        assertThat(delivered.channelPayloadSnapshot()).isEqualTo(payloadSnapshot);
    }

    @Test
    void messageEventRuleDefaultsContextEnrichmentsToEmptyArray() {
        Instant now = Instant.parse("2026-08-01T00:00:00Z");
        MessageEventRule rule = MessageEventRule.enabled(
                1L,
                1L,
                10L,
                "kyc-approved",
                "KYC approved",
                MessageTriggerKey.event("kyc.approved", 1),
                0,
                "{}",
                "[]",
                "[]",
                "{}",
                "{}",
                "document_record",
                "9101",
                1001L,
                now
        );

        assertThat(rule.contextEnrichments()).isEqualTo("[]");
    }
}
