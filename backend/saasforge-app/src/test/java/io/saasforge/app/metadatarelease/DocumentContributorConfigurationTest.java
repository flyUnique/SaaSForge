package io.saasforge.app.metadatarelease;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.DocumentMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.DocumentPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseFileSourceProvider;
import io.saasforge.app.metadatarelease.config.DocumentContributorConfiguration;
import io.saasforge.app.metadatarelease.config.DocumentSourceConfiguration;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.file.application.FileApplicationService;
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

class DocumentContributorConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DocumentSourceConfiguration.class, DocumentContributorConfiguration.class))
            .withBean(PortableArtifactJson.class, PortableArtifactJson::new)
            .withBean(ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(InstallationMaterialRepository.class, () -> mock(InstallationMaterialRepository.class));
    @Test void onlyActualNativeFileAndInstallationServicesEnableBothProtocolsAndSourceFiles() {
        runner.withBean(DocumentTemplateInstallationService.class, () -> mock(DocumentTemplateInstallationService.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class)).run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(DocumentMetadataContributor.class)
                            .hasSingleBean(DocumentPortableArtifactExporter.class).hasSingleBean(ReleaseFileSourceProvider.class);
                    assertThat(context.getBean(MetadataContributor.class)).isSameAs(context.getBean(MetadataApplicationContributor.class));
                });
        runner.withBean(DocumentTemplateInstallationService.class, () -> mock(DocumentTemplateInstallationService.class)).run(context ->
                assertThat(context).hasNotFailed().doesNotHaveBean(DocumentMetadataContributor.class).doesNotHaveBean(ReleaseFileSourceProvider.class));
        runner.withBean(FileApplicationService.class, () -> mock(FileApplicationService.class)).run(context ->
                assertThat(context).hasNotFailed().doesNotHaveBean(DocumentMetadataContributor.class).doesNotHaveBean(ReleaseFileSourceProvider.class));
    }
}
