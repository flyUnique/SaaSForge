package io.saasforge.app.workflow.config;

import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.app.workflow.application.WorkflowGraphExecuteReadyAsyncJobHandler;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WorkflowSchedulingBoundaryTest {
    @Test
    void workflowOnlyRegistersAnAsyncHandlerWithoutAScheduledTaskTimerOrExecutor() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(WorkflowGraphExecutionAutoConfiguration.class))
                .withBean(GraphWorkflowEngine.class, () -> mock(GraphWorkflowEngine.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean(ScheduledTaskHandler.class);
                    var handler = context.getBean(WorkflowGraphExecuteReadyAsyncJobHandler.class);
                    assertThat(Arrays.stream(handler.getClass().getMethods())
                            .filter(method -> method.isAnnotationPresent(Scheduled.class)))
                            .as("workflow must use the generic async-job schedule")
                            .isEmpty();
                    assertThat(context).doesNotHaveBean("workflowWakeupExecutor");
                });
    }
}
