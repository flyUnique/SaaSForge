package io.saasforge.app.metadatarelease;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.CachePolicyMetadataContributor;
import io.saasforge.app.metadatarelease.config.CacheContributorConfiguration;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataSchema;
import io.saasforge.cache.application.CachePolicyInstallationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class CacheContributorConfigurationTest {
    private final CachePolicyInstallationService service = mock(CachePolicyInstallationService.class);
    private final CachePolicyMetadataSchema schema = mock(CachePolicyMetadataSchema.class);
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CacheContributorConfiguration.class))
            .withBean(CachePolicyInstallationService.class, () -> service)
            .withBean(CachePolicyMetadataSchema.class, () -> schema)
            .withBean(PortableArtifactJson.class, PortableArtifactJson::new)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(io.saasforge.cache.port.CachePolicyRepository.class, () -> mock(io.saasforge.cache.port.CachePolicyRepository.class));

    @Test void oneCompleteContributorServesBothProtocolsWithoutIo() {
        runner.withBean(InstallationMaterialRepository.class, () -> materials).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(CachePolicyMetadataContributor.class);
            assertThat(context.getBean(MetadataContributor.class)).isSameAs(context.getBean(MetadataApplicationContributor.class));
            verifyNoInteractions(service, schema, materials);
        });
    }
    @Test void missingImmutableMaterialsDoesNotInstallPartialCapabilities() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(CachePolicyMetadataContributor.class));
    }
}
