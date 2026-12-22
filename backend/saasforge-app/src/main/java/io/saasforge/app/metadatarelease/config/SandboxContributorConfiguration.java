package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.SandboxMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.SandboxPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.binding.SandboxRouteBindingResolver;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService.Type;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {SandboxSourceConfiguration.class, SandboxBindingConfiguration.class,
        io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration.class})
@ConditionalOnBean({SandboxConfigurationInstallationService.class, SandboxPortableArtifactExporter.class, SandboxRouteBindingResolver.class,
        SandboxConfigurationService.class, InstallationMaterialRepository.class, PortableArtifactJson.class, Clock.class})
public class SandboxContributorConfiguration {
    @Bean @ConditionalOnMissingBean(name = "sandboxTemplateMetadataContributor")
    SandboxMetadataContributor sandboxTemplateMetadataContributor(SandboxConfigurationInstallationService service, SandboxPortableArtifactExporter exporter,
            SandboxRouteBindingResolver routes, SandboxConfigurationService configurations, InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        return new SandboxMetadataContributor(Type.SANDBOX_TEMPLATE, service, exporter, routes, configurations, materials, json, clock);
    }
    @Bean @ConditionalOnMissingBean(name = "sandboxProfileMetadataContributor")
    SandboxMetadataContributor sandboxProfileMetadataContributor(SandboxConfigurationInstallationService service, SandboxPortableArtifactExporter exporter,
            SandboxRouteBindingResolver routes, SandboxConfigurationService configurations, InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        return new SandboxMetadataContributor(Type.SANDBOX_PROFILE, service, exporter, routes, configurations, materials, json, clock);
    }
    @Bean @ConditionalOnMissingBean(name = "sandboxProviderRouteMetadataContributor")
    SandboxMetadataContributor sandboxProviderRouteMetadataContributor(SandboxConfigurationInstallationService service, SandboxPortableArtifactExporter exporter,
            SandboxRouteBindingResolver routes, SandboxConfigurationService configurations, InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        return new SandboxMetadataContributor(Type.SANDBOX_PROVIDER_ROUTE, service, exporter, routes, configurations, materials, json, clock);
    }
}
