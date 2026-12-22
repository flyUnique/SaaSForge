package io.saasforge.app.metadatarelease;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.FileParseProfileMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.FileParseProfilePortableArtifactExporter;
import io.saasforge.app.metadatarelease.config.FileParseProfileContributorConfiguration;
import io.saasforge.app.metadatarelease.config.FileParseProfileSourceConfiguration;
import io.saasforge.fileparsing.application.profile.FileParseProfileInstallationService;
import io.saasforge.iam.application.IamAuthenticationService;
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

class FileParseProfileContributorConfigurationTest {
    private final FileParseProfileInstallationService nativeService = mock(FileParseProfileInstallationService.class);
    private final IamAuthenticationService authentication = mock(IamAuthenticationService.class);
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FileParseProfileSourceConfiguration.class, FileParseProfileContributorConfiguration.class))
            .withBean(FileParseProfileInstallationService.class, () -> nativeService).withBean(IamAuthenticationService.class, () -> authentication)
            .withBean(PortableArtifactJson.class, PortableArtifactJson::new).withBean(ObjectMapper.class, ObjectMapper::new).withBean(Clock.class, Clock::systemUTC);

    @Test void sourceAndBothProtocolsAssembleWithoutIoAndDeclareOnlyRealAppOwnership() {
        runner.withBean(InstallationMaterialRepository.class, () -> materials).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(FileParseProfilePortableArtifactExporter.class).hasSingleBean(FileParseProfileMetadataContributor.class);
            assertThat(context.getBean(MetadataContributor.class)).isSameAs(context.getBean(MetadataApplicationContributor.class));
            assertThat(context.getBean(FileParseProfileMetadataContributor.class).descriptor().scopes()).containsExactly("APP");
            verifyNoInteractions(nativeService, authentication, materials);
        });
    }
    @Test void missingMaterialPersistenceDoesNotAdvertiseAContributor() {
        runner.run(context -> assertThat(context).hasNotFailed().hasSingleBean(FileParseProfilePortableArtifactExporter.class)
                .doesNotHaveBean(FileParseProfileMetadataContributor.class));
    }
}
