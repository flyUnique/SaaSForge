package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.adapter.IamInitializationMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.IamInitializationPortableArtifactExporter;
import io.saasforge.app.metadatarelease.config.IamInitializationContributorConfiguration;
import io.saasforge.iam.application.IamInitializationInstallationService;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.EnvironmentBindingRegistry;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class IamInitializationContributorConfigurationTest {
    @Test void nativeDefinitionAndQualifiedBindingCatalogEnableBothProtocols() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(IamInitializationContributorConfiguration.class))
                .withBean(IamInitializationInstallationService.class,()->mock(IamInitializationInstallationService.class))
                .withBean(IamInitializationPortableArtifactExporter.class,()->mock(IamInitializationPortableArtifactExporter.class))
                .withBean(InstallationMaterialRepository.class,()->mock(InstallationMaterialRepository.class))
                .withBean(EnvironmentBindingRegistry.class,()->mock(EnvironmentBindingRegistry.class))
                .withBean(PortableArtifactJson.class,PortableArtifactJson::new).withBean(Clock.class,Clock::systemUTC);
        runner.run(context->assertThat(context).hasNotFailed().doesNotHaveBean(IamInitializationMetadataContributor.class));
        runner.withBean(IamPermissionBindingCatalog.class,()->mock(IamPermissionBindingCatalog.class)).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(IamInitializationMetadataContributor.class);
            assertThat(context.getBean(MetadataContributor.class)).isSameAs(context.getBean(MetadataApplicationContributor.class));
        });
    }
}
