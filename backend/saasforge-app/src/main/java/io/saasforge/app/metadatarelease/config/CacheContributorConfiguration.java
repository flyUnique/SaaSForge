package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.CachePolicyMetadataContributor;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataSchema;
import io.saasforge.cache.application.CachePolicyInstallationService;
import io.saasforge.cache.autoconfigure.CacheInstallationAutoConfiguration;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Admitted by the complete metadata registry assembly, together with its source and capability catalogs. */
@AutoConfiguration(after = {CacheInstallationAutoConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({CachePolicyInstallationService.class, CachePolicyMetadataSchema.class, InstallationMaterialRepository.class,
        PortableArtifactJson.class, ObjectMapper.class, Clock.class, io.saasforge.cache.port.CachePolicyRepository.class})
public class CacheContributorConfiguration {
    @Bean
    @ConditionalOnMissingBean
    CachePolicyMetadataContributor cachePolicyMetadataContributor(CachePolicyInstallationService service, CachePolicyMetadataSchema schema,
            InstallationMaterialRepository materials, PortableArtifactJson json, ObjectMapper mapper, Clock clock, io.saasforge.cache.port.CachePolicyRepository policies) {
        return new CachePolicyMetadataContributor(service, schema, materials, json, mapper, clock, policies);
    }
}
