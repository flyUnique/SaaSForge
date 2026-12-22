package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.capability.LocalCapabilityDeployment;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentTarget;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = AgentRuntimeAutoConfiguration.class, before = AgentCapabilityDeploymentAutoConfiguration.class)
@ConditionalOnBean(LocalTrustedCapabilityHandler.class)
public class AgentLocalCapabilityDeploymentAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(name = "agentLocalCapabilityDeploymentTarget")
    AgentCapabilityDeploymentTarget agentLocalCapabilityDeploymentTarget(List<LocalTrustedCapabilityHandler> handlers) {
        return new AgentCapabilityDeploymentTarget(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, new LocalCapabilityDeployment(handlers));
    }
}
