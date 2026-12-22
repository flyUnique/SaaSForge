package io.saasforge.app.agent.stream;

import io.saasforge.agent.application.event.AgentRunEventQueryService;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentRunEventStreamConfigurationTest {

    @Test
    void registersStreamServiceWithSharedSchedulerAndBoundedDefaults() {
        streamContext(true, true)
                .withPropertyValues(
                        "saasforge.agent.event-stream.connection-timeout=30s",
                        "saasforge.agent.event-stream.poll-interval=5s",
                        "saasforge.agent.event-stream.batch-size=128"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AgentEventViewerSecurityContextResolver.class);
                    assertThat(context).hasSingleBean(AgentRunEventStreamService.class);
                    AgentRunEventStreamProperties properties = context.getBean(AgentRunEventStreamProperties.class);
                    assertThat(properties.getConnectionTimeout()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(properties.getPollInterval()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(properties.getBatchSize()).isEqualTo(128);
                });
    }

    @Test
    void backsOffWithoutCreatingAnAgentSpecificSchedulerWhenSharedSchedulerIsMissing() {
        streamContext(true, false)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentRunEventStreamService.class)
                        .doesNotHaveBean(TaskScheduler.class));
    }

    private static ApplicationContextRunner streamContext(boolean enabled, boolean includeScheduler) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentRunEventStreamConfiguration.class))

                .withBean(AgentRunEventQueryService.class, () -> mock(AgentRunEventQueryService.class))
                .withBean(AgentCurrentSecurityContextResolver.class,
                        () -> snapshot -> {
                            throw new UnsupportedOperationException("not used");
                        })
                .withBean(Clock.class, Clock::systemUTC);
        if (includeScheduler) {
            runner = runner.withBean(TaskScheduler.class, () -> mock(TaskScheduler.class));
        }
        return runner;
    }
}
