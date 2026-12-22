package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.app.metadatarelease.adapter.AgentReleaseMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AgentReleasePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import java.time.Clock;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentReleaseSourceConfiguration.class, MetadataReleaseBindingConfiguration.class})
@ConditionalOnBean({AgentReleaseInstallationService.class, AgentReleasePortableArtifactExporter.class,
        AgentCapabilityInstallationService.class, AgentSkillInstallationService.class, TenantBindingResolver.class,
        InstallationMaterialRepository.class, PortableArtifactJson.class, Clock.class})
public class AgentReleaseContributorConfiguration {
    @Bean @ConditionalOnMissingBean
    AgentReleaseMetadataContributor agentReleaseMetadataContributor(AgentReleaseInstallationService service, AgentReleasePortableArtifactExporter exporter,
            AgentCapabilityInstallationService capabilities, AgentSkillInstallationService skills, TenantBindingResolver tenants,
            List<EnvironmentBindingResolver> bindings, InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        return new AgentReleaseMetadataContributor(service, exporter, capabilities, skills, tenants, bindings, materials, json, clock);
    }
}
