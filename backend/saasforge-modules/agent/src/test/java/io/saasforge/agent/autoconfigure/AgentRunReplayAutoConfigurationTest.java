package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.AgentRunReplayService;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.query.AgentRuntimeQueryService;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.port.runtime.AgentRunReplayRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentRunReplayAutoConfigurationTest {

    @Test
    void registersReplayServiceWhenRuntimeAndPersistenceDependenciesExist() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentRunReplayAutoConfiguration.class))
                .withBean(AgentRuntimeQueryService.class, () -> mock(AgentRuntimeQueryService.class))
                .withBean(AgentThreadService.class, () -> mock(AgentThreadService.class))
                .withBean(AgentRunSubmissionService.class, () -> mock(AgentRunSubmissionService.class))
                .withBean(AgentRunReplayRepository.class, () -> mock(AgentRunReplayRepository.class))
                .withBean("agentTransactionOperations", TransactionOperations.class,
                        () -> mock(TransactionOperations.class))
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentRunReplayService.class));
    }

    @Test
    void backsOffWhenReplayRepositoryIsUnavailable() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentRunReplayAutoConfiguration.class))
                .withBean(AgentRuntimeQueryService.class, () -> mock(AgentRuntimeQueryService.class))
                .withBean(AgentThreadService.class, () -> mock(AgentThreadService.class))
                .withBean(AgentRunSubmissionService.class, () -> mock(AgentRunSubmissionService.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentRunReplayService.class));
    }
}
