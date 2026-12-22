package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobHandler;
import io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobHook;
import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciliationService;
import io.saasforge.agent.application.runtime.AgentRunResumeCoordinator;
import io.saasforge.agent.port.execution.AgentExecutionPort;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.ai.application.AiInvocationLifecycleService;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        after = {AgentRunControlAutoConfiguration.class, AgentScopeAutoConfiguration.class})
@ConditionalOnBean({
    AgentExecutionPort.class,
    AgentRunRepository.class,
    AgentRunResumeCoordinator.class,
    AgentRunDeliveryReconciliationService.class
})
public class AgentAsyncJobAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentRunAsyncJobHandler agentRunAsyncJobHandler(
            AgentExecutionPort runner, AgentRunRepository runs) {
        return new AgentRunAsyncJobHandler(runner, runs);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentRunAsyncJobHook agentRunAsyncJobHook(
            AgentRunResumeCoordinator resumeCoordinator,
            AgentRunDeliveryReconciliationService deliveryService,
            ObjectProvider<AiInvocationLifecycleService> aiInvocationLifecycleServiceProvider) {
        AiInvocationLifecycleService aiInvocationLifecycleService =
                aiInvocationLifecycleServiceProvider.getIfAvailable();
        if (aiInvocationLifecycleService == null) {
            return new AgentRunAsyncJobHook(resumeCoordinator, deliveryService);
        }
        return new AgentRunAsyncJobHook(
                resumeCoordinator, deliveryService, aiInvocationLifecycleService);
    }
}
