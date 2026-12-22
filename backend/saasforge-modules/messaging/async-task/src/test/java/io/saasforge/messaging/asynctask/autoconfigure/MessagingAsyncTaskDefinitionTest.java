package io.saasforge.messaging.asynctask.autoconfigure;

import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class MessagingAsyncTaskDefinitionTest {
    @Test void registersTheReliableTaskCapabilityWhileRuntimeDispatchIsStopped() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MessagingAsyncTaskDefinitionAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(MessagingChannelDefinition.class);
                    assertThat(context.getBean(MessagingChannelDefinition.class).code()).isEqualTo("async-job");
                    assertThat(context.getBean(MessagingChannelDefinition.class).reliableRequired()).isTrue();
                });
    }
}
