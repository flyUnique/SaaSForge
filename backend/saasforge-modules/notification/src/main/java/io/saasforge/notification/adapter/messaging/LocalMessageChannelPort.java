package io.saasforge.notification.adapter.messaging;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SendFailureDisposition;

import java.util.Objects;

public class LocalMessageChannelPort implements MessageChannelPort {

    private final MessageChannel channel;

    public LocalMessageChannelPort(MessageChannel channel) {
        this.channel = Objects.requireNonNull(channel, "channel must not be null");
    }

    @Override
    public MessageChannel channel() {
        return channel;
    }

    @Override
    public String providerCode() {
        return "local-" + channel.name().toLowerCase();
    }

    @Override
    public SendMessageResult send(SendMessageCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        if (channel != MessageChannel.INBOX) {
            return new SendMessageResult(false, null, "UNAVAILABLE", "CHANNEL_NOT_CONFIGURED",
                    "message channel requires a configured delivery provider", providerCode(),
                    SendFailureDisposition.PERMANENT);
        }
        return new SendMessageResult(
                true,
                providerCode() + "-" + command.deliveryId(),
                "ACCEPTED",
                null,
                null
        );
    }
}
