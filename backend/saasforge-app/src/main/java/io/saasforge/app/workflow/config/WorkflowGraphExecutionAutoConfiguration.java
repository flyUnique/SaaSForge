package io.saasforge.app.workflow.config;

import io.saasforge.app.workflow.application.AsyncTaskWorkflowGraphExecutionScheduler;
import io.saasforge.app.workflow.application.WorkflowGraphExecuteReadyAsyncJobHandler;
import io.saasforge.app.workflow.application.WorkflowGraphExecutionScheduler;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.workflow.autoconfigure.WorkflowRuntimeAutoConfiguration;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {
        AsyncTaskRuntimeAutoConfiguration.class,
        WorkflowRuntimeAutoConfiguration.class
})
public class WorkflowGraphExecutionAutoConfiguration {

    @Bean
    @ConditionalOnBean(AsyncJobService.class)
    @ConditionalOnMissingBean(WorkflowGraphExecutionScheduler.class)
    WorkflowGraphExecutionScheduler asyncTaskWorkflowGraphExecutionScheduler(AsyncJobService jobService) {
        return new AsyncTaskWorkflowGraphExecutionScheduler(jobService);
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowGraphExecutionScheduler.class)
    WorkflowGraphExecutionScheduler unavailableWorkflowGraphExecutionScheduler() {
        return command -> {
            throw new IllegalStateException("Workflow graph execution requires AsyncJobService");
        };
    }

    @Bean
    @ConditionalOnBean(GraphWorkflowEngine.class)
    @ConditionalOnMissingBean(WorkflowGraphExecuteReadyAsyncJobHandler.class)
    WorkflowGraphExecuteReadyAsyncJobHandler workflowGraphExecuteReadyAsyncJobHandler(
            GraphWorkflowEngine graphWorkflowEngine
    ) {
        return new WorkflowGraphExecuteReadyAsyncJobHandler(graphWorkflowEngine);
    }
}
