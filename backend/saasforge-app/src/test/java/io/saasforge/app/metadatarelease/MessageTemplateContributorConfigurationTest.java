package io.saasforge.app.metadatarelease;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.MessageTemplateMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.MessageTemplatePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseFileSourceProvider;
import io.saasforge.app.metadatarelease.config.MessageTemplateContributorConfiguration;
import io.saasforge.app.metadatarelease.config.MessageTemplateSourceConfiguration;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationTemplateReferenceCatalog;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class MessageTemplateContributorConfigurationTest {
    private final MessageTemplateInstallationService nativeService = mock(MessageTemplateInstallationService.class);
    private final FileApplicationService files = mock(FileApplicationService.class);
    private final IamAuthenticationService authentication = mock(IamAuthenticationService.class);
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final NotificationProviderBindingCatalog providers = mock(NotificationProviderBindingCatalog.class);
    private final NotificationTemplateReferenceCatalog references = mock(NotificationTemplateReferenceCatalog.class);
    private final MetadataOwnerAuthorizationPort owners = mock(MetadataOwnerAuthorizationPort.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessageTemplateSourceConfiguration.class, MessageTemplateContributorConfiguration.class))
            .withBean(MessageTemplateInstallationService.class, () -> nativeService)
            .withBean(FileApplicationService.class, () -> files)
            .withBean(IamAuthenticationService.class, () -> authentication)
            .withBean(InstallationMaterialRepository.class, () -> materials)
            .withBean(NotificationProviderBindingCatalog.class, () -> providers)
            .withBean(MetadataOwnerAuthorizationPort.class, () -> owners)
            .withBean(PortableArtifactJson.class, PortableArtifactJson::new)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(Clock.class, Clock::systemUTC);

    @Test void completeSourceAndBothProtocolsAssembleWithoutIo() {
        runner.withBean(NotificationTemplateReferenceCatalog.class, () -> references).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(MessageTemplateMetadataContributor.class).hasSingleBean(MessageTemplatePortableArtifactExporter.class);
            assertThat(context.getBean(MetadataContributor.class)).isSameAs(context.getBean(MetadataApplicationContributor.class));
            assertThat(context.getBean(ReleaseFileSourceProvider.class)).isSameAs(context.getBean(MessageTemplatePortableArtifactExporter.class));
            verifyNoInteractions(nativeService, files, authentication, materials, providers, references, owners);
        });
    }
    @Test void missingNativeReferenceCatalogDoesNotAdvertiseAnIncompleteContributor() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(MessageTemplateMetadataContributor.class));
    }
}
