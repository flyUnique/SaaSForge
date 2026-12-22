package io.saasforge.messaging.core.config;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.saasforge.messaging.core.MessageBrokerType;
import java.time.Duration;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "brokerType")
@JsonSubTypes({
    @JsonSubTypes.Type(value = KafkaConnectionSettings.class, name = "KAFKA"),
    @JsonSubTypes.Type(value = RocketMqConnectionSettings.class, name = "ROCKETMQ"),
    @JsonSubTypes.Type(value = RabbitConnectionSettings.class, name = "RABBITMQ")
})
public sealed interface BrokerConnectionSettings permits KafkaConnectionSettings, RocketMqConnectionSettings, RabbitConnectionSettings {
    MessageBrokerType brokerType();
    MessagingCredentialKind credentialKind();
    Duration timeout();
}
