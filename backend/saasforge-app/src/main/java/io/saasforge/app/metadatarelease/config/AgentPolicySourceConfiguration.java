package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.autoconfigure.AgentPolicyInstallationAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.application.policy.AgentPolicyInstallationService;
import io.saasforge.app.metadatarelease.adapter.AgentPolicyPortableArtifactExporter;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentPolicyInstallationAutoConfiguration.class, MetadataReleaseJsonConfiguration.class},
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({AgentPolicyInstallationService.class, IamAuthenticationService.class, AgentReleaseRepository.class,
        AgentDefinitionRepository.class, AgentCapabilityRepository.class, MetadataOwnerAuthorizationPort.class, PortableArtifactJson.class})
public class AgentPolicySourceConfiguration {
    @Bean @ConditionalOnMissingBean
    AgentPolicyPortableArtifactExporter agentPolicyPortableArtifactExporter(AgentPolicyInstallationService service, IamAuthenticationService authentication,
            AgentReleaseRepository releases, AgentDefinitionRepository definitions, AgentCapabilityRepository capabilities,
            MetadataOwnerAuthorizationPort authority, PortableArtifactJson json) {
        return new AgentPolicyPortableArtifactExporter(service, authentication, releases, definitions, capabilities, authority, json);
    }
}
