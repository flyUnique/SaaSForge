package io.saasforge.app.agent.config;

import io.saasforge.app.agent.workflow.AgentWorkflowRunSignalHook;
import io.saasforge.app.workflow.application.WorkflowGraphExecutionScheduler;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentWorkflowSignalAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentWorkflowSignalAutoConfiguration.class))
            .withBean(WorkflowSignalService.class, () -> mock(WorkflowSignalService.class))
            .withBean(WorkflowGraphExecutionScheduler.class, () -> mock(WorkflowGraphExecutionScheduler.class))
            .withBean(WorkflowRuntimeTransactions.class, WorkflowRuntimeTransactions::direct);

    @Test
    void registersAgentWorkflowRunSignalHookWhenAgentRuntimeIsEnabled() {
        contextRunner

                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentWorkflowRunSignalHook.class));
    }

    @Test
    void failsVisiblyWhenSignalRuntimeHasNoTransactionBoundary() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentWorkflowSignalAutoConfiguration.class))

                .withBean(WorkflowSignalService.class, () -> mock(WorkflowSignalService.class))
                .withBean(WorkflowGraphExecutionScheduler.class, () -> mock(WorkflowGraphExecutionScheduler.class))
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasMessageContaining("WorkflowRuntimeTransactions"));
    }



    @Test
    void backsOffWhenWorkflowSignalServiceIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentWorkflowSignalAutoConfiguration.class))

                .withBean(WorkflowGraphExecutionScheduler.class, () -> mock(WorkflowGraphExecutionScheduler.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentWorkflowRunSignalHook.class));
    }

    @Test
    void backsOffWhenWorkflowGraphExecutionSchedulerIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentWorkflowSignalAutoConfiguration.class))

                .withBean(WorkflowSignalService.class, () -> mock(WorkflowSignalService.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentWorkflowRunSignalHook.class));
    }
}
