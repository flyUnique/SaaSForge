package io.saasforge.notification.autoconfigure;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.notification.application.MessageTemplateDefinitionValidator;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.port.MessageInstallationRepository;
import io.saasforge.notification.port.NotificationRepository;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class NotificationTemplateInstallationAutoConfigurationTest {
    private final NotificationRepository runtime = mock(NotificationRepository.class);
    private final MessageInstallationRepository installations = mock(MessageInstallationRepository.class);
    private final MetadataOwnerAuthorizationPort authority = mock(MetadataOwnerAuthorizationPort.class);
    private final MessageTemplateDefinitionValidator validator = mock(MessageTemplateDefinitionValidator.class);
    private final io.saasforge.notification.port.MessageTemplateInstallationFilePort files = mock(io.saasforge.notification.port.MessageTemplateInstallationFilePort.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withBean(io.saasforge.metadata.installation.NativeInstallationJournal.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeInstallationJournal.class))
            .withConfiguration(AutoConfigurations.of(NotificationTemplateInstallationAutoConfiguration.class))
            .withBean(NotificationRepository.class, () -> runtime).withBean(MessageInstallationRepository.class, () -> installations)
            .withBean(io.saasforge.notification.port.MessageTemplateInstallationFilePort.class, () -> files)
            .withBean(MessageTemplateDefinitionValidator.class, () -> validator).withBean(Clock.class, Clock::systemUTC);
    @Test void missingFreshAuthorityLeavesNoUnprotectedInstaller() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(MessageTemplateInstallationService.class));
    }
    @Test void ownedInstallerRegistersOnceWithoutDatabaseIo() {
        runner.withBean(MetadataOwnerAuthorizationPort.class, () -> authority).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(MessageTemplateInstallationService.class);
            verifyNoInteractions(runtime, installations, authority, validator, files);
        });
    }
}
