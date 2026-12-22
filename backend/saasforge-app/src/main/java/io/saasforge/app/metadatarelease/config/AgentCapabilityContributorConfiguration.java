package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.binding.ExecutorBindingResolver;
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

@AutoConfiguration(after = {AgentCapabilitySourceConfiguration.class, MetadataReleaseBindingConfiguration.class})
@ConditionalOnBean({AgentCapabilityInstallationService.class, AgentCapabilityPortableArtifactExporter.class, AgentCapabilityDeploymentPort.class,
        AgentMcpConnectionRepository.class, TenantBindingResolver.class, PermissionBindingResolver.class, ExecutorBindingResolver.class,
        InstallationMaterialRepository.class, PortableArtifactJson.class, Clock.class})
public class AgentCapabilityContributorConfiguration {
    @Bean @ConditionalOnMissingBean
    AgentCapabilityMetadataContributor agentCapabilityMetadataContributor(AgentCapabilityInstallationService service,
            AgentCapabilityPortableArtifactExporter exporter, AgentCapabilityDeploymentPort deployment, AgentMcpConnectionRepository connections,
            TenantBindingResolver tenants, List<EnvironmentBindingResolver> bindings, InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        return new AgentCapabilityMetadataContributor(service, exporter, deployment, connections, tenants, bindings, materials, json, clock);
    }
}
