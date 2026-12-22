package io.saasforge.notification.application.recipient;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class TriggerFieldRecipientStrategyResolverTest {

    private final TriggerFieldRecipientStrategyResolver resolver = new TriggerFieldRecipientStrategyResolver();

    @Test
    void resolvesCustomerRecipientFromTriggerField() {
        RecipientStrategyResolution resolution = resolver.resolve(command(
                Map.of("customerId", "3001"),
                List.of(MessageChannel.INBOX),
                Map.of("recipientType", "CUSTOMER", "recipientIdField", "customerId")
        ));

        assertThat(resolution.resolvedRecipients()).singleElement()
                .satisfies(recipient -> {
                    assertThat(recipient.recipientType()).isEqualTo(RecipientType.CUSTOMER);
                    assertThat(recipient.recipientId()).isEqualTo("3001");
                    assertThat(recipient.channels()).containsExactly(MessageChannel.INBOX);
                });
        assertThat(resolution.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.RESOLVED);
    }

    @Test
    void resolvesChannelRecipientFromTriggerField() {
        RecipientStrategyResolution resolution = resolver.resolve(command(
                Map.of("channelId", "6201"),
                List.of(MessageChannel.INBOX),
                Map.of("recipientType", "EXTERNAL_SUBJECT", "recipientIdField", "channelId")
        ));

        assertThat(resolution.resolvedRecipients()).singleElement()
                .satisfies(recipient -> {
                    assertThat(recipient.recipientType()).isEqualTo(RecipientType.EXTERNAL_SUBJECT);
                    assertThat(recipient.recipientId()).isEqualTo("6201");
                });
    }

    @Test
    void resolvesPhoneRecipientOnlyForSmsChannel() {
        RecipientStrategyResolution resolution = resolver.resolve(command(
                Map.of(
                        "phoneRecipientId", "applicant-phone:1001",
                        "phoneRecipientIdHash", "phone-hash",
                        "phoneRecipientIdMask", "157****2637"
                ),
                List.of(MessageChannel.SMS, MessageChannel.INBOX),
                Map.of("recipientType", "PHONE_NUMBER", "recipientIdField", "phoneRecipientId")
        ));

        assertThat(resolution.resolvedRecipients()).singleElement()
                .satisfies(recipient -> {
                    assertThat(recipient.recipientType()).isEqualTo(RecipientType.PHONE_NUMBER);
                    assertThat(recipient.addressHash()).isEqualTo("phone-hash");
                    assertThat(recipient.addressMask()).isEqualTo("157****2637");
                    assertThat(recipient.channels()).containsExactly(MessageChannel.SMS);
                    assertThat(recipient.directAddressAllowed()).isFalse();
                });
    }

    @Test
    void allowsDirectEmailOnlyWhenExplicitlyConfigured() {
        RecipientStrategyResolution resolution = resolver.resolve(command(
                Map.of("emailAddress", "customer@example.com"),
                List.of(MessageChannel.EMAIL),
                Map.of(
                        "recipientType", "EMAIL_ADDRESS",
                        "recipientIdField", "emailAddress",
                        "directAddressAllowed", true
                )
        ));

        assertThat(resolution.resolvedRecipients()).singleElement()
                .satisfies(recipient -> {
                    assertThat(recipient.recipientType()).isEqualTo(RecipientType.EMAIL_ADDRESS);
                    assertThat(recipient.recipientId()).isEqualTo("customer@example.com");
                    assertThat(recipient.directAddressAllowed()).isTrue();
                    assertThat(recipient.addressHash()).isNull();
                });
    }

    @Test
    void reportsMissingAddressHashForResolverBackedPhoneRecipient() {
        RecipientStrategyResolution resolution = resolver.resolve(command(
                Map.of("phoneRecipientId", "challenge:3001"),
                List.of(MessageChannel.SMS),
                Map.of("recipientType", "PHONE_NUMBER", "recipientIdField", "phoneRecipientId")
        ));

        assertThat(resolution.resolvedRecipients()).isEmpty();
        assertThat(resolution.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.FAILED);
        assertThat(resolution.summary().errorCode()).isEqualTo("TRIGGER_FIELD_RECIPIENT_HASH_FIELD_MISSING");
    }

    @Test
    void reportsMissingTriggerField() {
        RecipientStrategyResolution resolution = resolver.resolve(command(
                Map.of(),
                List.of(MessageChannel.INBOX),
                Map.of("recipientType", "CUSTOMER", "recipientIdField", "customerId")
        ));

        assertThat(resolution.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.FAILED);
        assertThat(resolution.summary().errorCode()).isEqualTo("TRIGGER_FIELD_RECIPIENT_FIELD_MISSING");
    }

    private static ResolveMessageRecipientsCommand command(
            Map<String, String> variables,
            List<MessageChannel> requestedChannels,
            Map<String, Object> configPayload
    ) {
        return new ResolveMessageRecipientsCommand(
                context(),
                "event-1",
                MessageTriggerKey.event("kyc.approved", 1),
                "document_record",
                "9101",
                variables,
                requestedChannels,
                configPayload
        );
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(1L, "tenant", "PLATFORM", "Tenant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace"
        );
    }
}
