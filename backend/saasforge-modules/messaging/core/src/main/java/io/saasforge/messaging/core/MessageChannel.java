package io.saasforge.messaging.core;

import java.util.Objects;

public record MessageChannel(
        String channelCode,
        MessageBrokerType brokerType,
        MessagePublishMode publishMode,
        MessageDestination destination
) {

    public MessageChannel {
        if (channelCode == null || channelCode.isBlank()) {
            throw new IllegalArgumentException("channelCode must not be blank");
        }
        Objects.requireNonNull(brokerType, "brokerType must not be null");
        Objects.requireNonNull(publishMode, "publishMode must not be null");
        Objects.requireNonNull(destination, "destination must not be null");
    }
}
