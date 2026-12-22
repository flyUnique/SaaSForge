package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.autoconfigure.AgentCapabilityInstallationAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentCapabilityInstallationAutoConfiguration.class, MetadataReleaseJsonConfiguration.class},
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({AgentCapabilityInstallationService.class, IamAuthenticationService.class, AgentCapabilityRepository.class,
        AgentMcpConnectionRepository.class, IamPermissionBindingCatalog.class, PortableArtifactJson.class})
public class AgentCapabilitySourceConfiguration {
    @Bean @ConditionalOnMissingBean
    AgentCapabilityPortableArtifactExporter agentCapabilityPortableArtifactExporter(AgentCapabilityInstallationService service,
            IamAuthenticationService authentication, AgentCapabilityRepository repository, IamPermissionBindingCatalog permissions,
            AgentMcpConnectionRepository connections, PortableArtifactJson json) {
        return new AgentCapabilityPortableArtifactExporter(service, authentication, repository, permissions, connections, json);
    }
}
