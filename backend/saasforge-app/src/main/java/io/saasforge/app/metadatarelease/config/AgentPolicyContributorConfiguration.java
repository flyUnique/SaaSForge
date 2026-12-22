package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.application.policy.AgentPolicyInstallationService;
import io.saasforge.app.metadatarelease.adapter.AgentPolicyMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AgentPolicyPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.binding.AgentNativeVersionBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentPolicySourceConfiguration.class, AgentReleaseBindingConfiguration.class,
        AgentCapabilityBindingConfiguration.class, MetadataReleaseBindingConfiguration.class})
@ConditionalOnBean(value = {AgentPolicyInstallationService.class, AgentPolicyPortableArtifactExporter.class, TenantBindingResolver.class,
        InstallationMaterialRepository.class, PortableArtifactJson.class, Clock.class},
        name = {"agentReleaseVersionBindingResolver", "agentCapabilityVersionBindingResolver"})
public class AgentPolicyContributorConfiguration {
    @Bean @ConditionalOnMissingBean
    AgentPolicyMetadataContributor agentPolicyMetadataContributor(AgentPolicyInstallationService service, AgentPolicyPortableArtifactExporter exporter,
            @Qualifier("agentReleaseVersionBindingResolver") AgentNativeVersionBindingResolver releases,
            @Qualifier("agentCapabilityVersionBindingResolver") AgentNativeVersionBindingResolver capabilities,
            TenantBindingResolver tenants, InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        return new AgentPolicyMetadataContributor(service, exporter, releases, capabilities, tenants, materials, json, clock);
    }
}
