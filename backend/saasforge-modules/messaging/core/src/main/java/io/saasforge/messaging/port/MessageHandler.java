package io.saasforge.messaging.port;

import io.saasforge.messaging.core.MessageEnvelope;

public interface MessageHandler {

    String consumerCode();

    String channelCode();

    void handle(MessageEnvelope envelope);
}
