package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.application.thread.AgentConversationQueryService;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentConversationRunReader;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AgentConversationQueryAutoConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentConversationQueryAutoConfiguration.class))
            .withBean(AgentThreadService.class, () -> mock(AgentThreadService.class))
            .withBean(AgentRunStepRepository.class, () -> mock(AgentRunStepRepository.class))
            .withBean(AgentApprovalRepository.class, () -> mock(AgentApprovalRepository.class));

    @Test
    void requiresTheScopedConversationProjection() {
        context.run(result -> assertThat(result).hasNotFailed().doesNotHaveBean(AgentConversationQueryService.class));
        context.withBean(AgentConversationRunReader.class, () -> mock(AgentConversationRunReader.class))
                .run(result -> assertThat(result).hasNotFailed().hasSingleBean(AgentConversationQueryService.class));
    }
}
