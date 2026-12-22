package io.saasforge.app.metadatarelease;

import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.port.AiModelDeploymentRevisionPort;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.app.metadatarelease.adapter.AiPromptMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AiPromptPortableArtifactExporter;
import io.saasforge.app.metadatarelease.config.AiPromptContributorConfiguration;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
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

class AiPromptContributorConfigurationTest {
    @Test void bothProtocolsRequireActualModelDeploymentAndPermissionCatalogs() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AiPromptContributorConfiguration.class))
                .withBean(AiPromptInstallationService.class,()->mock(AiPromptInstallationService.class))
                .withBean(AiPromptPortableArtifactExporter.class,()->mock(AiPromptPortableArtifactExporter.class))
                .withBean(InstallationMaterialRepository.class,()->mock(InstallationMaterialRepository.class))
                .withBean(IamPermissionBindingCatalog.class,()->mock(IamPermissionBindingCatalog.class))
                .withBean(io.saasforge.iam.application.IamAuthenticationService.class,()->mock(io.saasforge.iam.application.IamAuthenticationService.class))
                .withBean(io.saasforge.iam.port.IamAppRepository.class,()->mock(io.saasforge.iam.port.IamAppRepository.class))
                .withBean(AiModelProfileRegistry.class,()->mock(AiModelProfileRegistry.class))
                .withBean(AiModelProfileCapabilityResolver.class,()->mock(AiModelProfileCapabilityResolver.class))
                .withBean(PortableArtifactJson.class,PortableArtifactJson::new).withBean(Clock.class,Clock::systemUTC);
        runner.run(context->assertThat(context).hasNotFailed().doesNotHaveBean(AiPromptMetadataContributor.class));
        var deploymentRunner = runner.withBean(AiModelDeploymentRevisionPort.class,()->mock(AiModelDeploymentRevisionPort.class));
        deploymentRunner.run(context->assertThat(context).hasNotFailed().doesNotHaveBean(AiPromptMetadataContributor.class));
        deploymentRunner.withBean(io.saasforge.ai.port.AiModelProfileCatalogRepository.class,
                ()->mock(io.saasforge.ai.port.AiModelProfileCatalogRepository.class)).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(AiPromptMetadataContributor.class);
            assertThat(context.getBean(MetadataContributor.class)).isSameAs(context.getBean(MetadataApplicationContributor.class));
        });
    }
}
