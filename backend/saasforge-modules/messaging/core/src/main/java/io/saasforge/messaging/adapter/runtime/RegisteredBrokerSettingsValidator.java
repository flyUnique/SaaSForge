package io.saasforge.messaging.adapter.runtime;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class RegisteredBrokerSettingsValidator implements MessagingConnectionSettingsValidator {
    private final Map<MessageBrokerType, BrokerClientFactory> factories;
    public RegisteredBrokerSettingsValidator(List<BrokerClientFactory> factories) {
        var indexed = new EnumMap<MessageBrokerType, BrokerClientFactory>(MessageBrokerType.class);
        for (var factory : factories) {
            if (indexed.putIfAbsent(factory.brokerType(), factory) != null) throw new IllegalArgumentException("duplicate Broker factory");
        }
        this.factories = Map.copyOf(indexed);
    }
    @Override public void validate(BrokerConnectionSettings settings) {
        var factory = factories.get(settings.brokerType());
        if (factory == null) throw new IllegalArgumentException("messaging Broker capability is unavailable");
        factory.validate(settings);
    }
}
