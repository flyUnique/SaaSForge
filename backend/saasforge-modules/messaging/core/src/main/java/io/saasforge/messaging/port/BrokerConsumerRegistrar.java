package io.saasforge.messaging.port;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageConsumerBinding;

public interface BrokerConsumerRegistrar {

    MessageBrokerType brokerType();

    void register(MessageConsumerBinding binding);
}
