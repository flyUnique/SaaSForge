package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.autoconfigure.AgentPersistenceAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.app.metadatarelease.adapter.binding.AgentNativeVersionBindingResolver;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = AgentPersistenceAutoConfiguration.class, afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({AgentDefinitionRepository.class, AgentReleaseRepository.class, MetadataOwnerAuthorizationPort.class})
public class AgentReleaseBindingConfiguration {
    @Bean @ConditionalOnMissingBean(name = "agentReleaseVersionBindingResolver")
    AgentNativeVersionBindingResolver agentReleaseVersionBindingResolver(AgentDefinitionRepository roots, AgentReleaseRepository versions, MetadataOwnerAuthorizationPort authority) {
        return AgentNativeVersionBindingResolver.release(roots, versions, authority);
    }
}
