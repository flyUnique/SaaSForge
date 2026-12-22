package io.saasforge.messaging.autoconfigure;

import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class MessagingBuiltInChannelsTest {
    @Test void registersTheEventCapabilityWithoutAConnectionOrDispatchRole() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MessagingBuiltInChannelsAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(MessagingChannelDefinition.class);
                    assertThat(context.getBean(MessagingChannelDefinition.class).code()).isEqualTo("domain-event");
                    assertThat(context.getBean(MessagingChannelDefinition.class).reliableRequired()).isFalse();
                });
    }
}
