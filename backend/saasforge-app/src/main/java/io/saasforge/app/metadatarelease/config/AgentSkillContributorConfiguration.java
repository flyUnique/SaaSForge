package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.app.metadatarelease.adapter.AgentSkillMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.binding.PermissionBindingResolver;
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

@AutoConfiguration(after = {AgentSkillSourceConfiguration.class, MetadataReleaseBindingConfiguration.class})
@ConditionalOnBean({AgentSkillInstallationService.class, AgentSkillPortableArtifactExporter.class, AgentCapabilityInstallationService.class,
        AgentMcpConnectionRepository.class, TenantBindingResolver.class, PermissionBindingResolver.class, InstallationMaterialRepository.class,
        PortableArtifactJson.class, Clock.class})
public class AgentSkillContributorConfiguration {
    @Bean @ConditionalOnMissingBean
    AgentSkillMetadataContributor agentSkillMetadataContributor(AgentSkillInstallationService service, AgentSkillPortableArtifactExporter exporter,
            AgentCapabilityInstallationService capabilities, AgentMcpConnectionRepository connections, TenantBindingResolver tenants,
            List<EnvironmentBindingResolver> bindings, InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        return new AgentSkillMetadataContributor(service, exporter, capabilities, connections, tenants, bindings, materials, json, clock);
    }
}
