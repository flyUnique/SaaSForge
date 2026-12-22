package io.saasforge.app.metadatapublication.config;

import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationService;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.util.List;

@AutoConfiguration(after = {MetadataChangeRuntimeAutoConfiguration.class}, afterName = {
        "io.saasforge.app.metadatapublication.config.DataMetadataPublicationConfiguration",
        "io.saasforge.app.metadatapublication.config.PlatformMetadataPublicationConfiguration",
        "io.saasforge.app.metadatapublication.config.IntelligencePublicationConfiguration",
        "io.saasforge.app.metadatapublication.config.DocumentMetadataConfiguration",
        "io.saasforge.app.metadatachange.config.AgentPolicyMetadataVersionConfiguration"
})
@ConditionalOnBean(MetadataRevisionReader.class)
public class MetadataPublicationConfiguration {
    @Bean
    @ConditionalOnMissingBean
    MetadataPublicationService metadataPublicationService(MetadataRevisionReader reader, List<MetadataPublicationProvider> providers) {
        return new MetadataPublicationService(reader, providers);
    }

}
