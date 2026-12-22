package io.saasforge.app.agent.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.autoconfigure.AgentApplicationAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentRuntimeAutoConfiguration;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.app.agent.workflow.AgentWorkflowNodeExecutorResolver;
import io.saasforge.app.agent.workflow.AgentWorkflowToolCapabilityDispatcher;
import io.saasforge.app.agent.workflow.AgentWorkflowToolNodeExecutorResolver;
import io.saasforge.app.agent.workflow.DefaultAgentWorkflowToolCapabilityDispatcher;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.app.workflow.authority.persistence.WorkflowRunExecutionAuthorityPersistenceConfiguration;
import io.saasforge.workflow.autoconfigure.WorkflowPersistenceAutoConfiguration;
import io.saasforge.workflow.autoconfigure.WorkflowRuntimeAutoConfiguration;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(
        after = {
                AgentApplicationAutoConfiguration.class,
                AgentRuntimeAutoConfiguration.class,
                WorkflowPersistenceAutoConfiguration.class,
                WorkflowRunExecutionAuthorityPersistenceConfiguration.class
        },
        before = WorkflowRuntimeAutoConfiguration.class
)
public class AgentWorkflowNodeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(AgentWorkflowNodeExecutorResolver.class)
    @ConditionalOnBean({
            AgentRunSubmissionService.class,
            WorkflowInstanceRepository.class,
            WorkflowRunExecutionAuthorityRepository.class
    })
    AgentWorkflowNodeExecutorResolver agentWorkflowNodeExecutorResolver(
            AgentRunSubmissionService submissions,
            WorkflowInstanceRepository workflowInstances,
            WorkflowRunExecutionAuthorityRepository executionAuthorities,
            ObjectProvider<Clock> clockProvider
    ) {
        return new AgentWorkflowNodeExecutorResolver(
                submissions,
                workflowInstances,
                executionAuthorities,
                clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }

    @Bean
    @ConditionalOnMissingBean(AgentWorkflowToolCapabilityDispatcher.class)
    @ConditionalOnBean(AgentCapabilityRepository.class)
    AgentWorkflowToolCapabilityDispatcher agentWorkflowToolCapabilityDispatcher(
            AgentCapabilityRepository capabilities,
            ObjectProvider<CapabilityExecutor> executors,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<AgentMetrics> metricsProvider,
            ObjectProvider<AgentTracePort> tracePortProvider
    ) {
        return new DefaultAgentWorkflowToolCapabilityDispatcher(
                capabilities,
                executors.orderedStream().toList(),
                clockProvider.getIfAvailable(Clock::systemUTC),
                metricsProvider.getIfAvailable(AgentMetrics::noop),
                tracePortProvider.getIfAvailable(AgentTracePort::noop)
        );
    }

}
