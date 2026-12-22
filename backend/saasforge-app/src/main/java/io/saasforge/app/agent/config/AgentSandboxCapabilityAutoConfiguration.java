package io.saasforge.app.agent.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.autoconfigure.AgentRuntimeAutoConfiguration;
import io.saasforge.app.agent.sandbox.AgentSandboxCapabilityExecutor;
import io.saasforge.app.agent.sandbox.AgentSandboxCapabilityPublicationValidator;
import io.saasforge.sandbox.application.SandboxRouteResolver;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.autoconfigure.SandboxExecutionAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {
        AgentRuntimeAutoConfiguration.class,
        SandboxExecutionAutoConfiguration.class
})
@ConditionalOnClass({
        AgentSandboxCapabilityExecutor.class,
        SandboxExecutionFacade.class
})
@ConditionalOnBean(SandboxExecutionFacade.class)
public class AgentSandboxCapabilityAutoConfiguration {

    @Bean
    @ConditionalOnBean({SandboxRouteResolver.class, SandboxProviderRegistry.class})
    @ConditionalOnMissingBean
    public AgentSandboxCapabilityPublicationValidator agentSandboxCapabilityPublicationValidator(
            SandboxRouteResolver routes, SandboxProviderRegistry providers) {
        return new AgentSandboxCapabilityPublicationValidator(routes, providers);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentSandboxCapabilityExecutor agentSandboxCapabilityExecutor(
            SandboxExecutionFacade sandboxExecutionFacade,
            ObjectMapper objectMapper
    ) {
        return new AgentSandboxCapabilityExecutor(sandboxExecutionFacade, objectMapper);
    }
}
