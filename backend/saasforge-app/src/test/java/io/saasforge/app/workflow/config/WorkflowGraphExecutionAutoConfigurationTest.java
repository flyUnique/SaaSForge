package io.saasforge.app.workflow.config;

import io.saasforge.app.workflow.application.AsyncTaskWorkflowGraphExecutionScheduler;
import io.saasforge.app.workflow.application.WorkflowGraphExecuteReadyAsyncJobHandler;
import io.saasforge.app.workflow.application.WorkflowGraphExecutionScheduler;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WorkflowGraphExecutionAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WorkflowGraphExecutionAutoConfiguration.class));

    @Test
    void registersAsyncTaskSchedulerWhenAsyncJobServiceExists() {
        contextRunner
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(WorkflowGraphExecutionScheduler.class);
                    assertThat(context.getBean(WorkflowGraphExecutionScheduler.class))
                            .isInstanceOf(AsyncTaskWorkflowGraphExecutionScheduler.class);
                });
    }

    @Test
    void reportsUnavailableSchedulerWhenAsyncJobServiceIsMissing() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(WorkflowGraphExecutionScheduler.class);
            assertThat(context.getBean(WorkflowGraphExecutionScheduler.class))
                    .isNotInstanceOf(AsyncTaskWorkflowGraphExecutionScheduler.class);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> context.getBean(WorkflowGraphExecutionScheduler.class).schedule(null))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("AsyncJobService");
        });
    }

    @Test
    void registersGraphAsyncJobHandlerOnlyWhenGraphEngineExists() {
        contextRunner
                .withBean(GraphWorkflowEngine.class, () -> mock(GraphWorkflowEngine.class))
                .run(context -> assertThat(context).hasSingleBean(WorkflowGraphExecuteReadyAsyncJobHandler.class));

        contextRunner.run(context -> assertThat(context)
                .doesNotHaveBean(WorkflowGraphExecuteReadyAsyncJobHandler.class));
    }
}
