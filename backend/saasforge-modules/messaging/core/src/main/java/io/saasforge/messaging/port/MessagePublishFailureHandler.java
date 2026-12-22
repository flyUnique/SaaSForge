package io.saasforge.messaging.port;

import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageEnvelope;

@FunctionalInterface
public interface MessagePublishFailureHandler {

    void handle(MessageChannel channel, MessageEnvelope envelope, RuntimeException exception);

    static MessagePublishFailureHandler noOp() {
        return (channel, envelope, exception) -> {
        };
    }
}
