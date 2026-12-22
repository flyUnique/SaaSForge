package io.saasforge.app.agent.stream;

import io.saasforge.agent.application.thread.AgentConversationQueryService;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentConversationStreamConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentConversationStreamConfiguration.class))
            .withBean(AgentConversationQueryService.class, () -> mock(AgentConversationQueryService.class))
            .withBean(AgentCurrentSecurityContextResolver.class, () -> mock(AgentCurrentSecurityContextResolver.class))
            .withBean(Clock.class, Clock::systemUTC);

    @Test
    void usesTheSharedSchedulerWithoutDependingOnRunEventQueries() {
        runner.withBean(TaskScheduler.class, () -> mock(TaskScheduler.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentConversationStreamService.class)
                        .doesNotHaveBean(AgentRunEventStreamService.class));
    }

    @Test
    void backsOffWhenSharedSchedulerIsUnavailable() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentConversationStreamService.class));
    }
}
