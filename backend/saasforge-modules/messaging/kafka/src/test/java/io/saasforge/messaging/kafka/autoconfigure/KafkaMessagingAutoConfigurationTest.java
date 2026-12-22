package io.saasforge.messaging.kafka.autoconfigure;

import io.saasforge.messaging.kafka.KafkaBrokerClientFactory;
import io.saasforge.messaging.kafka.KafkaBrokerMessageSender;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class KafkaMessagingAutoConfigurationTest {
    @Test void registersMechanismWithoutCredentialsOrSdkConnections() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(KafkaMessagingAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(KafkaBrokerClientFactory.class);
                    assertThat(context).doesNotHaveBean(KafkaBrokerMessageSender.class);
                    assertThat(context).doesNotHaveBean(org.springframework.kafka.core.KafkaTemplate.class);
                });
    }
}
