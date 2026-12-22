package io.saasforge.notification.adapter.messaging;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LocalMessageChannelPortTest {
    @Test
    void acceptsThePersistedInboxChannel() {
        var result = new LocalMessageChannelPort(MessageChannel.INBOX).send(command(MessageChannel.INBOX));
        assertThat(result.accepted()).isTrue();
        assertThat(result.providerMessageId()).isEqualTo("local-inbox-3");
    }

    @Test
    void unconfiguredExternalChannelsCannotReportDeliverySuccess() {
        for (MessageChannel channel : new MessageChannel[]{MessageChannel.SMS, MessageChannel.DINGTALK, MessageChannel.EMAIL}) {
            var result = new LocalMessageChannelPort(channel).send(command(channel));
            assertThat(result.accepted()).as("unconfigured %s", channel).isFalse();
            assertThat(result.providerMessageId()).isNull();
            assertThat(result.errorCode()).isEqualTo("CHANNEL_NOT_CONFIGURED");
            assertThat(result.failureDisposition()).isEqualTo(SendFailureDisposition.PERMANENT);
        }
    }

    private static SendMessageCommand command(MessageChannel channel) {
        return new SendMessageCommand(1L, 2L, 3L, channel, "local", null, RecipientType.SYS_USER, "1001",
                null, null, false, "Subject", "Body", null, null, Map.of(), "trace");
    }
}
