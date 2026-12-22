package io.saasforge.scheduledtask.autoconfigure;

import io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduledTaskNodeAutoConfigurationTest {
    @Test
    void providesNodeIdentityWhenSpringSchedulerIsDisabled() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ScheduledTaskNodeAutoConfiguration.class))
                .withPropertyValues("saasforge.scheduled-task.node-id=manual-worker-1", "saasforge.scheduled-task.spring.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ScheduledTaskNodeIdentity.class);
                    assertThat(context.getBean(ScheduledTaskNodeIdentity.class).nodeId()).isEqualTo("manual-worker-1");
                });
    }
}
