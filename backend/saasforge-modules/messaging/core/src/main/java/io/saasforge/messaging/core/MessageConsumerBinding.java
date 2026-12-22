package io.saasforge.messaging.core;

import java.util.Objects;

public record MessageConsumerBinding(String consumerCode, MessageChannel channel) {

    public MessageConsumerBinding {
        if (consumerCode == null || consumerCode.isBlank()) {
            throw new IllegalArgumentException("consumerCode must not be blank");
        }
        Objects.requireNonNull(channel, "channel must not be null");
    }
}
