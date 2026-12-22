package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.runtime.AgentAfterCommitActions;
import io.saasforge.agent.application.runtime.AgentRunCancellationService;
import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciliationService;
import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.application.runtime.AgentRunResumeCoordinator;
import io.saasforge.agent.application.runtime.AgentRunWakeupService;
import io.saasforge.agent.application.runtime.DefaultAgentRunWakeupService;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.port.AsyncJobRepository;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(
        after = {AgentScopeAutoConfiguration.class, AsyncTaskRuntimeAutoConfiguration.class})
@ConditionalOnBean({
    AgentRunHostService.class,
    AgentRunRepository.class,
    AsyncJobControlService.class,
    AsyncJobRepository.class
})
public class AgentRunControlAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentAfterCommitActions agentAfterCommitActions(
            org.springframework.transaction.PlatformTransactionManager manager) {
        var outside = new org.springframework.transaction.support.TransactionTemplate(manager);
        outside.setPropagationBehavior(
                org.springframework.transaction.TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        return new AgentAfterCommitActions(outside);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunResumeCoordinator agentRunResumeCoordinator(
            AgentRunRepository runs,
            AsyncJobControlService jobControl,
            AgentRunHostService stateCoordinator,
            AgentAsyncJobStatusPort jobs,
            Clock clock) {
        return new AgentRunResumeCoordinator(runs, jobControl, stateCoordinator, clock, jobs);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunDeliveryReconciliationService agentRunDeliveryReconciliationService(
            AgentRunRepository runs,
            AgentAsyncJobStatusPort jobs,
            AgentRunHostService coordinator,
            AsyncJobControlService jobControl,
            Clock clock) {
        return new AgentRunDeliveryReconciliationService(
                runs, jobs, coordinator, clock, jobControl);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunWakeupService agentRunWakeupService(
            AgentRunRepository runs,
            AgentRunResumeCoordinator resumeCoordinator,
            AgentAfterCommitActions afterCommit) {
        return new DefaultAgentRunWakeupService(runs, resumeCoordinator, afterCommit);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunCancellationService agentRunCancellationService(
            AgentRunHostService coordinator,
            AsyncJobControlService jobControl,
            @org.springframework.beans.factory.annotation.Qualifier("agentTransactionOperations")
                    org.springframework.transaction.support.TransactionOperations transactions,
            AgentAfterCommitActions afterCommit) {
        return new AgentRunCancellationService(coordinator, jobControl, transactions, afterCommit);
    }
}
