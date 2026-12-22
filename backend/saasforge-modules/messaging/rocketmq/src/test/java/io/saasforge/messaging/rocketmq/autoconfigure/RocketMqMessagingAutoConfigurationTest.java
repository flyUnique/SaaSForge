package io.saasforge.messaging.rocketmq.autoconfigure;

import io.saasforge.messaging.rocketmq.RocketMqBrokerClientFactory;
import io.saasforge.messaging.rocketmq.RocketMqBrokerMessageSender;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class RocketMqMessagingAutoConfigurationTest {
    @Test void registersMechanismWithoutCredentialsOrSdkConnections() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(RocketMqMessagingAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(RocketMqBrokerClientFactory.class);
                    assertThat(context).doesNotHaveBean(RocketMqBrokerMessageSender.class);
                    assertThat(context).doesNotHaveBean(org.apache.rocketmq.client.producer.DefaultMQProducer.class);
                });
    }
}
