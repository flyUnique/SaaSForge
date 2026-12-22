package io.saasforge.app.agent.config;

import io.saasforge.app.agent.workflow.AgentWorkflowRunSignalHook;
import io.saasforge.app.workflow.application.WorkflowGraphExecutionScheduler;
import io.saasforge.app.workflow.config.WorkflowGraphExecutionAutoConfiguration;
import io.saasforge.workflow.autoconfigure.WorkflowRuntimeAutoConfiguration;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {
        WorkflowRuntimeAutoConfiguration.class,
        WorkflowGraphExecutionAutoConfiguration.class
})
@ConditionalOnBean({
        WorkflowSignalService.class,
        WorkflowGraphExecutionScheduler.class
})
public class AgentWorkflowSignalAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(AgentWorkflowRunSignalHook.class)
    AgentWorkflowRunSignalHook agentWorkflowRunSignalHook(
            WorkflowSignalService signals,
            WorkflowGraphExecutionScheduler scheduler,
            WorkflowRuntimeTransactions transactions
    ) {
        return new AgentWorkflowRunSignalHook(signals, scheduler, transactions);
    }
}
