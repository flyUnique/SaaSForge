package io.saasforge.app.metadatarelease;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.WorkflowMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.WorkflowPortableArtifactExporter;
import io.saasforge.app.metadatarelease.config.WorkflowContributorConfiguration;
import io.saasforge.app.metadatarelease.config.WorkflowSourceConfiguration;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class WorkflowContributorConfigurationTest {
    private final WorkflowTemplateInstallationService nativeService = mock(WorkflowTemplateInstallationService.class);
    private final IamAuthenticationService authentication = mock(IamAuthenticationService.class);
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WorkflowSourceConfiguration.class, WorkflowContributorConfiguration.class))
            .withBean(WorkflowTemplateInstallationService.class, () -> nativeService)
            .withBean(IamAuthenticationService.class, () -> authentication)
            .withBean(PortableArtifactJson.class, PortableArtifactJson::new)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(Clock.class, Clock::systemUTC);

    @Test void sourceAndBothProtocolsAssembleWithoutPerformingNativeOrExternalIo() {
        runner.withBean(InstallationMaterialRepository.class, () -> materials).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(WorkflowPortableArtifactExporter.class).hasSingleBean(WorkflowMetadataContributor.class);
            assertThat(context.getBean(MetadataContributor.class)).isSameAs(context.getBean(MetadataApplicationContributor.class));
            assertThat(context.getBean(WorkflowMetadataContributor.class).descriptor().preparationMode())
                    .isEqualTo(io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE);
            verifyNoInteractions(nativeService, authentication, materials);
        });
    }
    @Test void missingMaterialPersistenceDoesNotAdvertiseAnApplicationContributor() {
        runner.run(context -> assertThat(context).hasNotFailed().hasSingleBean(WorkflowPortableArtifactExporter.class)
                .doesNotHaveBean(WorkflowMetadataContributor.class));
    }
}
