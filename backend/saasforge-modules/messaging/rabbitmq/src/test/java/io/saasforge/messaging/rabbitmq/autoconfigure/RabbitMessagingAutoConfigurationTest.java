package io.saasforge.messaging.rabbitmq.autoconfigure;

import io.saasforge.messaging.rabbitmq.RabbitBrokerClientFactory;
import io.saasforge.messaging.rabbitmq.RabbitBrokerMessageSender;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class RabbitMessagingAutoConfigurationTest {
    @Test void registersMechanismWithoutCredentialsOrSdkConnections() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(RabbitMessagingAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(RabbitBrokerClientFactory.class);
                    assertThat(context).doesNotHaveBean(RabbitBrokerMessageSender.class);
                    assertThat(context).doesNotHaveBean(org.springframework.amqp.rabbit.core.RabbitTemplate.class);
                });
    }
}
