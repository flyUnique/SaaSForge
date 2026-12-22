package io.saasforge.messaging.adapter.runtime;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.port.BrokerConsumerSwitch;

import java.util.Objects;
import java.util.function.BooleanSupplier;

public final class DefaultBrokerConsumerSwitch implements BrokerConsumerSwitch {

    private final MessageBrokerType brokerType;
    private final BooleanSupplier enabled;

    public DefaultBrokerConsumerSwitch(MessageBrokerType brokerType, BooleanSupplier enabled) {
        this.brokerType = Objects.requireNonNull(brokerType, "brokerType must not be null");
        this.enabled = Objects.requireNonNull(enabled, "enabled must not be null");
    }

    @Override
    public MessageBrokerType brokerType() {
        return brokerType;
    }

    @Override
    public boolean enabled() {
        return enabled.getAsBoolean();
    }
}
