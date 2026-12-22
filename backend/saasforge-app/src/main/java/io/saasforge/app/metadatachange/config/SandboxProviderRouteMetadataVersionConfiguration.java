package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.sandbox.SandboxProviderRouteMetadataVersionProvider;
import io.saasforge.sandbox.autoconfigure.SandboxPersistenceAutoConfiguration;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {SandboxPersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class},
        before = MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({SandboxConfigurationRepository.class, MetadataRevisionRepository.class})
public class SandboxProviderRouteMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(SandboxProviderRouteMetadataVersionProvider.class)
    SandboxProviderRouteMetadataVersionProvider sandboxProviderRouteMetadataVersionProvider(SandboxConfigurationRepository p0, MetadataSnapshotCodec codec) {
        return new SandboxProviderRouteMetadataVersionProvider(p0, codec);
    }
}
