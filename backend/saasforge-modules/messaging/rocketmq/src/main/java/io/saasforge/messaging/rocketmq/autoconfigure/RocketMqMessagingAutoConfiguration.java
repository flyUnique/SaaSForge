package io.saasforge.messaging.rocketmq.autoconfigure;

import io.saasforge.messaging.rocketmq.RocketMqBrokerClientFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.saasforge.messaging.autoconfigure.MessagingRuntimeAutoConfiguration")
public class RocketMqMessagingAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(RocketMqBrokerClientFactory.class)
    public RocketMqBrokerClientFactory rocketMqBrokerClientFactory() { return new RocketMqBrokerClientFactory(); }
}
