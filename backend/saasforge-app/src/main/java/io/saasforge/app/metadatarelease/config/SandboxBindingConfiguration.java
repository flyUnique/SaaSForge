package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.binding.SandboxRouteBindingResolver;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = SandboxSourceConfiguration.class)
@ConditionalOnBean({SandboxConfigurationInstallationService.class, SandboxConfigurationRepository.class, SandboxProviderRegistry.class})
public class SandboxBindingConfiguration {
    @Bean @ConditionalOnMissingBean
    SandboxRouteBindingResolver sandboxRouteBindingResolver(SandboxConfigurationInstallationService service, SandboxConfigurationRepository repository, SandboxProviderRegistry providers) {
        return new SandboxRouteBindingResolver(service, repository, providers);
    }
}
