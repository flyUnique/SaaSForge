package io.saasforge.app.agent.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.app.agent.workflow.AgentWorkflowToolCapabilityDispatcher;
import io.saasforge.app.agent.workflow.AgentWorkflowToolNodeExecutorResolver;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.workflow.port.WorkflowInstanceRepository;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = {AgentWorkflowNodeAutoConfiguration.class})
public class AgentWorkflowToolNodeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(AgentWorkflowToolNodeExecutorResolver.class)
    @ConditionalOnBean({
            AgentWorkflowToolCapabilityDispatcher.class,
            WorkflowInstanceRepository.class,
            WorkflowRunExecutionAuthorityRepository.class,
            AgentCurrentSecurityContextResolver.class
    })
    AgentWorkflowToolNodeExecutorResolver agentWorkflowToolNodeExecutorResolver(
            AgentWorkflowToolCapabilityDispatcher dispatcher,
            WorkflowInstanceRepository workflowInstances,
            WorkflowRunExecutionAuthorityRepository executionAuthorities,
            AgentCurrentSecurityContextResolver currentSecurityContexts,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new AgentWorkflowToolNodeExecutorResolver(
                dispatcher,
                workflowInstances,
                executionAuthorities,
                currentSecurityContexts,
                objectMapperProvider.getIfAvailable(ObjectMapper::new),
                clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }
}
