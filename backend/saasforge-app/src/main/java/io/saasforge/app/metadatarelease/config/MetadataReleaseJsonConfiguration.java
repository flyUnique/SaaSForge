package io.saasforge.app.metadatarelease.config;

import io.saasforge.metadata.json.NativeMetadataRevisionJsonModule;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class MetadataReleaseJsonConfiguration {
    @Bean
    @ConditionalOnMissingBean(NativeMetadataRevisionJsonModule.class)
    NativeMetadataRevisionJsonModule nativeMetadataRevisionJsonModule() {
        return new NativeMetadataRevisionJsonModule();
    }

    @Bean
    @ConditionalOnMissingBean
    PortableArtifactJson portableArtifactJson() {
        return new PortableArtifactJson();
    }
}
