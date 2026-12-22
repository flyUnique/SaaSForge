package io.saasforge.messaging.rocketmq;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;

@FunctionalInterface
public interface RocketMqConsumerFactory {

    DefaultMQPushConsumer create(String consumerGroup);
}
