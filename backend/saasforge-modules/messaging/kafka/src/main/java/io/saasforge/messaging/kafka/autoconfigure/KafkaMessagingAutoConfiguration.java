package io.saasforge.messaging.kafka.autoconfigure;

import io.saasforge.messaging.kafka.KafkaBrokerClientFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.saasforge.messaging.autoconfigure.MessagingRuntimeAutoConfiguration")
public class KafkaMessagingAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(KafkaBrokerClientFactory.class)
    public KafkaBrokerClientFactory kafkaBrokerClientFactory() { return new KafkaBrokerClientFactory(); }
}
