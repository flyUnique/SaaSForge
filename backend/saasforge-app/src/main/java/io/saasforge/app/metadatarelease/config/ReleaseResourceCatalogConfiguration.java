package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.JdbcReleaseResourceDirectory;
import io.saasforge.app.metadatarelease.query.ReleaseResourceCatalogService;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(after = {MetadataReleaseWebConfiguration.class, MetadataChangeRuntimeAutoConfiguration.class})
@ConditionalOnBean({ReleasePromotionService.class, MetadataResourceRegistry.class, MetadataRevisionReader.class, JdbcTemplate.class})
public class ReleaseResourceCatalogConfiguration {
    @Bean @ConditionalOnMissingBean(ReleaseResourceCatalogService.Directory.class)
    ReleaseResourceCatalogService.Directory releaseResourceDirectory(JdbcTemplate jdbc) {
        return new JdbcReleaseResourceDirectory(jdbc);
    }

    @Bean @ConditionalOnMissingBean
    ReleaseResourceCatalogService releaseResourceCatalogService(ReleasePromotionService promotions,
            MetadataResourceRegistry registry, MetadataRevisionReader histories, ReleaseResourceCatalogService.Directory directory) {
        return new ReleaseResourceCatalogService(promotions, registry, histories, directory);
    }
}
