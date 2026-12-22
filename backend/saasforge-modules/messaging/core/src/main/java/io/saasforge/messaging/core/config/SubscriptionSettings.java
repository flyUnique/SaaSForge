package io.saasforge.messaging.core.config;

import io.saasforge.messaging.core.MessageBrokerType;
import java.util.Objects;

public record SubscriptionSettings(String consumerCode, String groupName, String queueName, String bindingKey,
                                   MessagingInitialPosition initialPosition, int concurrency) {
    public SubscriptionSettings {
        consumerCode = MessagingConfigValues.code(consumerCode);
        if (groupName != null) groupName = MessagingConfigValues.text(groupName, 128, "groupName");
        if (queueName != null) queueName = MessagingConfigValues.text(queueName, 128, "queueName");
        if (bindingKey != null) bindingKey = MessagingConfigValues.text(bindingKey, 255, "bindingKey");
        Objects.requireNonNull(initialPosition, "initialPosition is required");
        if (concurrency < 1 || concurrency > 64) throw new IllegalArgumentException("consumer concurrency must be between1 and64");
    }
    public void validateFor(MessageBrokerType broker) {
        if (broker == MessageBrokerType.RABBITMQ) {
            if (groupName != null || queueName == null || bindingKey == null || initialPosition != MessagingInitialPosition.NONE) {
                throw new IllegalArgumentException("RabbitMQ requires Queue and BindingKey, without a Group or offset strategy");
            }
        } else if (groupName == null || queueName != null || bindingKey != null || initialPosition == MessagingInitialPosition.NONE
                || !groupName.matches("[a-zA-Z0-9._-]{1,128}")
                || (broker == MessageBrokerType.ROCKETMQ && groupName.contains("."))) {
            throw new IllegalArgumentException("invalid broker consumer Group or offset strategy");
        }
    }
}
