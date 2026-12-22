package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.adapter.asynctask.AsyncTaskAgentAsyncJobStatusAdapter;
import io.saasforge.agent.application.runtime.AgentRunCancellationService;
import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciliationService;
import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.application.runtime.AgentRunResumeCoordinator;
import io.saasforge.agent.application.runtime.AgentRunWakeupService;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.port.AsyncJobRepository;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

class AgentRunControlAutoConfigurationTest {

    @Test
    void registersWakeResumeAndCancellationControlWithoutOwningAClockSchedule() {
        controlContext()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentAsyncJobStatusPort.class)
                                        .hasSingleBean(AsyncTaskAgentAsyncJobStatusAdapter.class)
                                        .hasSingleBean(AgentRunResumeCoordinator.class)
                                        .hasSingleBean(AgentRunWakeupService.class)
                                        .hasSingleBean(AgentRunCancellationService.class)
                                        .hasSingleBean(
                                                AgentRunDeliveryReconciliationService.class));
    }

    @Test
    void assemblesWithoutCentralAudit() {
        controlContext()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentRunResumeCoordinator.class)
                                        .hasSingleBean(AgentRunWakeupService.class)
                                        .hasSingleBean(AgentRunCancellationService.class));
    }


    private static ApplicationContextRunner controlContext() {
        ApplicationContextRunner runner =
                new ApplicationContextRunner()
                        .withConfiguration(
                                AutoConfigurations.of(
                                        AgentRunControlAutoConfiguration.class,
                                        AgentAsyncJobStatusAutoConfiguration.class))

                        .withBean(Clock.class, Clock::systemUTC)
                        .withBean(
                                org.springframework.transaction.PlatformTransactionManager.class,
                                () ->
                                        mock(
                                                org.springframework.transaction
                                                        .PlatformTransactionManager.class))
                        .withBean(
                                "agentTransactionOperations",
                                org.springframework.transaction.support.TransactionOperations.class,
                                org.springframework.transaction.support.TransactionOperations
                                        ::withoutTransaction)
                        .withBean(AgentRunRepository.class, () -> mock(AgentRunRepository.class))
                        .withBean(AgentRunHostService.class, () -> mock(AgentRunHostService.class))
                        .withBean(
                                AsyncJobControlService.class,
                                () -> mock(AsyncJobControlService.class))
                        .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class));

        return runner;
    }
}
