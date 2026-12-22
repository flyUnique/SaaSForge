package io.saasforge.messaging.port;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageEnvelope;

public interface BrokerMessageSender {

    MessageBrokerType brokerType();

    void send(MessageEnvelope envelope, MessageChannel channel);
}
