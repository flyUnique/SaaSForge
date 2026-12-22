package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.autoconfigure.AgentSkillInstallationAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentSkillInstallationAutoConfiguration.class, AgentCapabilitySourceConfiguration.class, MetadataReleaseJsonConfiguration.class},
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({AgentSkillInstallationService.class, AgentSkillReleaseRepository.class, AgentCapabilityRepository.class,
        AgentCapabilityPortableArtifactExporter.class, IamAuthenticationService.class, IamPermissionBindingCatalog.class,
        AgentMcpConnectionRepository.class, MetadataOwnerAuthorizationPort.class, PortableArtifactJson.class})
public class AgentSkillSourceConfiguration {
    @Bean @ConditionalOnMissingBean
    AgentSkillPortableArtifactExporter agentSkillPortableArtifactExporter(AgentSkillInstallationService service, AgentSkillReleaseRepository releases,
            AgentCapabilityRepository capabilities, AgentCapabilityPortableArtifactExporter capabilityExporter, IamAuthenticationService authentication,
            IamPermissionBindingCatalog permissions, AgentMcpConnectionRepository connections, MetadataOwnerAuthorizationPort authority, PortableArtifactJson json) {
        return new AgentSkillPortableArtifactExporter(service, releases, capabilities, capabilityExporter, authentication, permissions, connections, authority, json);
    }
}
