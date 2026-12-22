package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.config.ReleaseResourceCatalogConfiguration;
import io.saasforge.app.metadatarelease.query.ReleaseResourceCatalogService;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReleaseResourceCatalogConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ReleaseResourceCatalogConfiguration.class))
            .withBean(MetadataResourceRegistry.class, () -> mock(MetadataResourceRegistry.class))
            .withBean(MetadataRevisionReader.class, () -> mock(MetadataRevisionReader.class))
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class));

    @Test void ownDirectoryAndCatalogAssembleTogetherWithoutSelfConditionalBeansOrReportingFlags() {
        runner.withBean(ReleasePromotionService.class, () -> mock(ReleasePromotionService.class))

                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(ReleaseResourceCatalogService.class)
                        .hasSingleBean(ReleaseResourceCatalogService.Directory.class));
    }
    @Test void missingReleaseMechanismDoesNotRegisterUnusableCatalog() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ReleaseResourceCatalogService.class));
    }
}
