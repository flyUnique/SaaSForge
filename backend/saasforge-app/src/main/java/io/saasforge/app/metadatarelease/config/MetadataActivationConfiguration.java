package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.MetadataReleaseAdapterConfiguration;
import io.saasforge.metadatarelease.core.ReleaseActivationContextService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.core.routing.RouteRegistry;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;


@AutoConfiguration(after = {MetadataReleaseRuntimeConfiguration.class, io.saasforge.app.metadatarelease.adapter.MetadataReleaseAdapterConfiguration.class}, before = MetadataReleaseWebConfiguration.class)
@ConditionalOnBean({ReleasePreflightService.class, ReleaseInstallationRepository.class, RouteRegistry.class})
public class MetadataActivationConfiguration {
    @Bean
    @ConditionalOnMissingBean(ReleaseActivationContextService.class)
    ReleaseActivationContextService releaseActivationContextService(
            ReleasePreflightService preflights,
            ReleaseInstallationRepository installations,
            RouteRegistry registry,
            Environment environment
    ) {
        return new ReleaseActivationContextService(
                preflights, installations, registry, MetadataReleaseEnvironmentResolver.resolve(environment));
    }

}
