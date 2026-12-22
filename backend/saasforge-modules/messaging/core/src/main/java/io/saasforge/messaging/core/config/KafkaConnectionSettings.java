package io.saasforge.messaging.core.config;

import io.saasforge.messaging.core.MessageBrokerType;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

public record KafkaConnectionSettings(List<String> endpoints, KafkaSecurityProtocol securityProtocol,
                                      KafkaAuthentication authentication, Duration timeout) implements BrokerConnectionSettings {
    public KafkaConnectionSettings {
        endpoints = MessagingConfigValues.endpoints(endpoints);
        Objects.requireNonNull(securityProtocol, "Kafka security protocol is required");
        Objects.requireNonNull(authentication, "Kafka authentication is required");
        timeout = MessagingConfigValues.timeout(timeout);
        if (securityProtocol.name().startsWith("SASL_") != (authentication != KafkaAuthentication.NONE)) {
            throw new IllegalArgumentException("Kafka SASL protocol and authentication must agree");
        }
    }
    public KafkaConnectionSettings(List<String> endpoints, String protocol, String authentication, Duration timeout) {
        this(endpoints, KafkaSecurityProtocol.valueOf(protocol), KafkaAuthentication.parse(authentication), timeout);
    }
    @Override public MessageBrokerType brokerType() { return MessageBrokerType.KAFKA; }
    @Override public MessagingCredentialKind credentialKind() {
        return authentication == KafkaAuthentication.NONE ? MessagingCredentialKind.NONE : MessagingCredentialKind.USERNAME_PASSWORD;
    }
}
