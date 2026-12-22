package io.saasforge.messaging.core.config;

import io.saasforge.messaging.core.MessageBrokerType;
import java.util.Map;

public record RabbitDestination(String exchange, String routingKey) implements BrokerDestinationSettings {
    public RabbitDestination {
        exchange = MessagingConfigValues.text(exchange, 255, "exchange");
        routingKey = MessagingConfigValues.text(routingKey, 255, "routingKey");
    }
    @Override public void validateFor(MessageBrokerType broker) {
        if (broker != MessageBrokerType.RABBITMQ) throw new IllegalArgumentException("Rabbit destination requires RABBITMQ");
    }
    @Override public Map<String, String> transportValues() { return Map.of("exchange", exchange, "routing-key", routingKey); }
}
