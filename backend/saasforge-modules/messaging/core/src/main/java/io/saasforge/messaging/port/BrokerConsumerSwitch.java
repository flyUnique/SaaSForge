package io.saasforge.messaging.port;

import io.saasforge.messaging.core.MessageBrokerType;

public interface BrokerConsumerSwitch {

    MessageBrokerType brokerType();

    boolean enabled();
}
