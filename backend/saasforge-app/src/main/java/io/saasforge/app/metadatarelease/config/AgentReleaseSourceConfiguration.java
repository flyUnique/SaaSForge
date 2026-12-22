package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort;
import io.saasforge.app.metadatarelease.adapter.AgentReleasePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentReleaseInstallationAutoConfiguration.class, io.saasforge.app.agent.file.AgentReleaseAvatarSourceConfiguration.class, AgentCapabilitySourceConfiguration.class,
        AgentSkillSourceConfiguration.class, MetadataReleaseJsonConfiguration.class},
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({AgentReleaseInstallationService.class, AgentCapabilityRepository.class, AgentSkillReleaseRepository.class,
        AgentCapabilityPortableArtifactExporter.class, AgentSkillPortableArtifactExporter.class, IamAuthenticationService.class,
        AiModelProfileRegistry.class, AgentModelProfileCompatibilityPort.class,
        AgentReleaseAvatarSourcePort.class, PortableArtifactJson.class})
public class AgentReleaseSourceConfiguration {
    @Bean @ConditionalOnMissingBean
    AgentReleasePortableArtifactExporter agentReleasePortableArtifactExporter(AgentReleaseInstallationService service,
            AgentCapabilityRepository capabilities, AgentSkillReleaseRepository skills, AgentSkillPortableArtifactExporter skillExporter,
            AgentCapabilityPortableArtifactExporter capabilityExporter, IamAuthenticationService authentication,
            AiModelProfileRegistry models, AgentModelProfileCompatibilityPort compatibility,
            AgentReleaseAvatarSourcePort avatars, PortableArtifactJson json) {
        return new AgentReleasePortableArtifactExporter(service, capabilities, skills, skillExporter, capabilityExporter, authentication,
                models, compatibility, avatars, json);
    }
}
