package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentReleaseResourcePort;
import io.saasforge.app.metadatarelease.adapter.AgentReleaseTargetResourceAdapter;
import io.saasforge.app.metadatarelease.adapter.binding.ModelProfileBindingResolver;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MetadataReleaseBindingConfiguration.class, before = AgentReleaseInstallationAutoConfiguration.class)
@ConditionalOnBean({ModelProfileBindingResolver.class, MetadataOwnerAuthorizationPort.class})
public class AgentReleaseTargetResourceConfiguration {
    @Bean @ConditionalOnMissingBean(AgentReleaseResourcePort.class)
    AgentReleaseTargetResourceAdapter agentReleaseTargetResourceAdapter(ModelProfileBindingResolver models,
            MetadataOwnerAuthorizationPort authority) {
        return new AgentReleaseTargetResourceAdapter(models, authority);
    }
}
