package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.capability.CompositeCapabilityDeployment;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentTarget;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = AgentLocalCapabilityDeploymentAutoConfiguration.class, before = AgentCapabilityInstallationAutoConfiguration.class)
@ConditionalOnBean(AgentCapabilityDeploymentTarget.class)
public class AgentCapabilityDeploymentAutoConfiguration {
    @Bean @ConditionalOnMissingBean(AgentCapabilityDeploymentPort.class)
    AgentCapabilityDeploymentPort agentCapabilityDeploymentPort(List<AgentCapabilityDeploymentTarget> targets) {
        return new CompositeCapabilityDeployment(targets);
    }
}
