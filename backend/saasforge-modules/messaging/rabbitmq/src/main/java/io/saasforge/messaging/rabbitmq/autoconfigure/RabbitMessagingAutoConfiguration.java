package io.saasforge.messaging.rabbitmq.autoconfigure;

import io.saasforge.messaging.rabbitmq.RabbitBrokerClientFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.saasforge.messaging.autoconfigure.MessagingRuntimeAutoConfiguration")
public class RabbitMessagingAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(RabbitBrokerClientFactory.class)
    public RabbitBrokerClientFactory rabbitBrokerClientFactory() { return new RabbitBrokerClientFactory(); }
}
