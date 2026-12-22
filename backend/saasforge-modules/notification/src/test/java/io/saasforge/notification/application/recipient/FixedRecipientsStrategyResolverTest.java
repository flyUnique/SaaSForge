package io.saasforge.notification.application.recipient;

import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FixedRecipientsStrategyResolverTest {

    private final FixedRecipientsStrategyResolver resolver = new FixedRecipientsStrategyResolver();

    @Test
    void fixedRecipientsAllowsPlainEmailAddressWithoutHashOrMask() {
        Map<String, Object> config = Map.of("recipients", List.of(Map.of(
                "recipientType", "EMAIL_ADDRESS",
                "recipientId", "plain@example.com",
                "channels", List.of("EMAIL")
        )));

        RecipientStrategyResolution result = resolver.resolve(command(config, MessageChannel.EMAIL));

        assertThat(result.resolvedRecipients()).extracting(ResolvedMessageRecipient::recipientId)
                .containsExactly("plain@example.com");
        assertThat(result.resolvedRecipients().getFirst().addressHash()).isNull();
        assertThat(result.resolvedRecipients().getFirst().addressMask()).isNull();
        assertThat(result.resolvedRecipients().getFirst().directAddressAllowed()).isTrue();
    }

    @Test
    void fixedRecipientsAllowsPlainPhoneNumberWithoutHashOrMask() {
        Map<String, Object> config = Map.of("recipients", List.of(Map.of(
                "recipientType", "PHONE_NUMBER",
                "recipientId", "+85251234567",
                "channels", List.of("SMS")
        )));

        RecipientStrategyResolution result = resolver.resolve(command(config, MessageChannel.SMS));

        assertThat(result.resolvedRecipients()).extracting(ResolvedMessageRecipient::recipientId)
                .containsExactly("+85251234567");
        assertThat(result.resolvedRecipients().getFirst().addressHash()).isNull();
        assertThat(result.resolvedRecipients().getFirst().addressMask()).isNull();
        assertThat(result.resolvedRecipients().getFirst().directAddressAllowed()).isTrue();
    }

    @Test
    void fixedRecipientsResolvesDingTalkGroupToDingTalkChannel() {
        Map<String, Object> config = Map.of("recipients", List.of(Map.of(
                "recipientType", "DINGTALK_GROUP",
                "recipientId", "ops-alerts",
                "channels", List.of("DINGTALK")
        )));

        RecipientStrategyResolution result = resolver.resolve(command(config, MessageChannel.DINGTALK));

        assertThat(result.resolvedRecipients()).singleElement().satisfies(recipient -> {
            assertThat(recipient.recipientType()).isEqualTo(RecipientType.DINGTALK_GROUP);
            assertThat(recipient.recipientId()).isEqualTo("ops-alerts");
            assertThat(recipient.channels()).containsExactly(MessageChannel.DINGTALK);
            assertThat(recipient.directAddressAllowed()).isFalse();
        });
    }

    @Test
    void fixedRecipientsRejectsWebhookFieldForDingTalkGroup() {
        Map<String, Object> config = Map.of("recipients", List.of(Map.of(
                "recipientType", "DINGTALK_GROUP",
                "recipientId", "ops-alerts",
                "webhook", "https://oapi.dingtalk.com/robot/send?access_token=hidden"
        )));

        assertThatThrownBy(() -> resolver.resolve(command(config, MessageChannel.DINGTALK)))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("unsupported fields");
    }

    @Test
    void fixedRecipientsReturnsOnlyRequestedChannels() {
        RecipientStrategyResolution result = resolver.resolve(command(
                configWithCustomerInbox(),
                MessageChannel.INBOX
        ));

        assertThat(result.resolvedRecipients()).extracting(ResolvedMessageRecipient::recipientType)
                .containsExactly(RecipientType.CUSTOMER);
        assertThat(result.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.RESOLVED);
    }

    @Test
    void fixedRecipientsAllowsNullExternalAddressFieldsForInternalRecipient() {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("recipientType", "SYS_USER");
        recipient.put("recipientId", "1001");
        recipient.put("addressHash", null);
        recipient.put("addressMask", null);
        recipient.put("channels", List.of("INBOX"));
        Map<String, Object> config = Map.of("recipients", List.of(recipient));

        RecipientStrategyResolution result = resolver.resolve(command(config, MessageChannel.INBOX));

        assertThat(result.resolvedRecipients()).extracting(ResolvedMessageRecipient::recipientId)
                .containsExactly("1001");
        assertThat(result.resolvedRecipients().getFirst().addressHash()).isNull();
        assertThat(result.resolvedRecipients().getFirst().addressMask()).isNull();
        assertThat(result.resolvedRecipients().getFirst().directAddressAllowed()).isFalse();
    }

    @Test
    void fixedRecipientsRejectsRawAddressFieldsAtAnyLevel() {
        Map<String, Object> config = Map.of(
                "email", "unmasked-contact-reference",
                "recipients", List.of(Map.of("recipientType", "CUSTOMER", "recipientId", "5001"))
        );

        assertThatThrownBy(() -> resolver.resolve(command(config, MessageChannel.INBOX)))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("raw address");
    }

    @Test
    void fixedRecipientsRejectsUnexpectedRecipientFields() {
        Map<String, Object> config = Map.of("recipients", List.of(Map.of(
                "recipientType", "EMAIL_ADDRESS",
                "recipientId", "plain@example.com",
                "applicantEmail", "plain@example.com"
        )));

        assertThatThrownBy(() -> resolver.resolve(command(config, MessageChannel.EMAIL)))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("unsupported fields");
    }

    @Test
    void fixedRecipientsRejectsInvalidAddressHashFormat() {
        Map<String, Object> config = Map.of("recipients", List.of(Map.of(
                "recipientType", "EMAIL_ADDRESS",
                "recipientId", "plain@example.com",
                "addressHash", "email-hash",
                "channels", List.of("EMAIL")
        )));

        assertThatThrownBy(() -> resolver.resolve(command(config, MessageChannel.EMAIL)))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("addressHash");
    }

    @Test
    void fixedRecipientsRejectsIncompatibleRecipientChannel() {
        Map<String, Object> config = Map.of("recipients", List.of(Map.of(
                "recipientType", "CUSTOMER",
                "recipientId", "5001",
                "channels", List.of("EMAIL")
        )));

        assertThatThrownBy(() -> resolver.resolve(command(config, MessageChannel.EMAIL)))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("incompatible");
    }

    @Test
    void fixedRecipientsReturnsEmptyWhenChannelsDoNotIntersect() {
        Map<String, Object> config = Map.of("recipients", List.of(Map.of(
                "recipientType", "CUSTOMER",
                "recipientId", "5001"
        )));

        RecipientStrategyResolution result = resolver.resolve(command(config, MessageChannel.EMAIL));

        assertThat(result.resolvedRecipients()).isEmpty();
        assertThat(result.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.EMPTY);
    }

    @Test
    void fixedRecipientsValidatesConfiguredChannelsAgainstBindingChannels() {
        RecipientStrategyBinding binding = new RecipientStrategyBinding(
                "FIXED_RECIPIENTS",
                List.of(MessageChannel.EMAIL),
                true,
                Map.of("recipients", List.of(Map.of(
                        "recipientType", "PHONE_NUMBER",
                        "recipientId", "+85251234567",
                        "channels", List.of("SMS")
                )))
        );

        assertThatThrownBy(() -> resolver.validateConfigPayload(binding))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("binding channels");
    }

    private static ResolveMessageRecipientsCommand command(Map<String, Object> config, MessageChannel channel) {
        return new ResolveMessageRecipientsCommand(null, null, null, null, null, Map.of(), List.of(channel), config);
    }

    private static Map<String, Object> configWithCustomerInbox() {
        return Map.of("recipients", List.of(Map.of(
                "recipientType", "CUSTOMER",
                "recipientId", "5001",
                "channels", List.of("INBOX")
        )));
    }
}
