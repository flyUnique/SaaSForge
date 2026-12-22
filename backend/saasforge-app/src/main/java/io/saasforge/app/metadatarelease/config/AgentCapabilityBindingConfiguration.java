package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.autoconfigure.AgentCapabilityDeploymentAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.app.metadatarelease.adapter.binding.AgentNativeVersionBindingResolver;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = AgentCapabilityDeploymentAutoConfiguration.class, afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({AgentCapabilityRepository.class, AgentCapabilityDeploymentPort.class, MetadataOwnerAuthorizationPort.class})
public class AgentCapabilityBindingConfiguration {
    @Bean @ConditionalOnMissingBean(name = "agentCapabilityVersionBindingResolver")
    AgentNativeVersionBindingResolver agentCapabilityVersionBindingResolver(AgentCapabilityRepository roots, AgentCapabilityDeploymentPort deployment, MetadataOwnerAuthorizationPort authority) {
        return AgentNativeVersionBindingResolver.capability(roots, deployment, authority);
    }
}
