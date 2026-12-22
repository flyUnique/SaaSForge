package io.saasforge.app.notification.file;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.notification.application.MessageTemplateDefinitionValidator;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.autoconfigure.NotificationTemplateInstallationAutoConfiguration;
import io.saasforge.notification.port.MessageInstallationRepository;
import io.saasforge.notification.port.MessageTemplateInstallationFilePort;
import io.saasforge.notification.port.NotificationRepository;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class MessageTemplateInstallationFileAutoConfigurationTest {
    private final FileApplicationService files = mock(FileApplicationService.class);
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final ReleaseAttachmentRepository transfers = mock(ReleaseAttachmentRepository.class);
    private final MessageInstallationRepository publications = mock(MessageInstallationRepository.class);
    private final NotificationRepository templates = mock(NotificationRepository.class);
    private final MetadataOwnerAuthorizationPort owners = mock(MetadataOwnerAuthorizationPort.class);
    private final EmailTemplateConfigurationParser email = mock(EmailTemplateConfigurationParser.class);
    private final MessageTemplateDefinitionValidator validator = mock(MessageTemplateDefinitionValidator.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withBean(io.saasforge.metadata.installation.NativeInstallationJournal.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeInstallationJournal.class)).withConfiguration(AutoConfigurations.of(
            MessageTemplateInstallationFileAutoConfiguration.class, NotificationTemplateInstallationAutoConfiguration.class))
            .withBean(NotificationRepository.class, () -> templates).withBean(MessageInstallationRepository.class, () -> publications)
            .withBean(MetadataOwnerAuthorizationPort.class, () -> owners).withBean(EmailTemplateConfigurationParser.class, () -> email)
            .withBean(MessageTemplateDefinitionValidator.class, () -> validator).withBean(Clock.class, Clock::systemUTC);
    @Test void missingMaterialMechanismLeavesNoUnqualifiedTemplateInstaller() {
        runner.withBean(FileApplicationService.class, () -> files).run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(MessageTemplateInstallationFilePort.class).doesNotHaveBean(MessageTemplateInstallationService.class));
    }
    @Test void completeNativeMechanismRegistersOnceInOrderWithoutIo() {
        runner.withBean(FileApplicationService.class, () -> files).withBean(InstallationMaterialRepository.class, () -> materials)
                .withBean(ReleaseAttachmentRepository.class, () -> transfers).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(MessageTemplateInstallationFileAuthority.class)
                    .hasSingleBean(MessageTemplateInstallationFilePort.class).hasSingleBean(MessageTemplateInstallationService.class);
            verifyNoInteractions(files, materials, transfers, publications, templates, owners, email, validator);
        });
    }
}
