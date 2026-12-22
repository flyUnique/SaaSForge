package io.saasforge.app.workflow.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.workflow.sandbox.WorkflowSandboxNodeExecutorResolver;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.autoconfigure.SandboxRuntimeAutoConfiguration;
import io.saasforge.workflow.autoconfigure.WorkflowPersistenceAutoConfiguration;
import io.saasforge.workflow.autoconfigure.WorkflowRuntimeAutoConfiguration;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(
        after = {
                SandboxRuntimeAutoConfiguration.class,
                WorkflowPersistenceAutoConfiguration.class
        },
        before = WorkflowRuntimeAutoConfiguration.class
)
@ConditionalOnClass({
        WorkflowSandboxNodeExecutorResolver.class,
        SandboxExecutionFacade.class
})
@ConditionalOnBean({
        SandboxExecutionFacade.class,
        WorkflowInstanceRepository.class
})
public class WorkflowSandboxNodeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(WorkflowSandboxNodeExecutorResolver.class)
    WorkflowSandboxNodeExecutorResolver workflowSandboxNodeExecutorResolver(
            SandboxExecutionFacade sandboxExecutionFacade,
            WorkflowInstanceRepository workflowInstances,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        return new WorkflowSandboxNodeExecutorResolver(
                sandboxExecutionFacade,
                workflowInstances,
                objectMapperProvider.getIfAvailable(ObjectMapper::new),
                clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }
}
