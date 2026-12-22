package io.saasforge.messaging.core.config;

import io.saasforge.messaging.core.MessageBrokerType;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

public record RocketMqConnectionSettings(List<String> endpoints, String producerGroup, boolean tls,
                                        MessagingCredentialKind credentialKind, Duration timeout) implements BrokerConnectionSettings {
    public RocketMqConnectionSettings {
        endpoints = MessagingConfigValues.endpoints(endpoints);
        producerGroup = MessagingConfigValues.code(producerGroup);
        Objects.requireNonNull(credentialKind, "RocketMQ credential kind is required");
        if (credentialKind != MessagingCredentialKind.NONE && credentialKind != MessagingCredentialKind.ACCESS_KEY) {
            throw new IllegalArgumentException("RocketMQ requires NONE or ACCESS_KEY credentials");
        }
        timeout = MessagingConfigValues.timeout(timeout);
    }
    @Override public MessageBrokerType brokerType() { return MessageBrokerType.ROCKETMQ; }
}
