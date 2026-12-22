package io.saasforge.notification.autoconfigure;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatachange.application.OwnedMetadataChangeService;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.application.MessageEventRuleInstallationService;
import io.saasforge.notification.application.MessageRuleValidator;
import io.saasforge.notification.port.MessageInstallationRepository;
import io.saasforge.notification.port.NotificationRepository;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class NotificationInstallationAutoConfigurationTest {
    private final NotificationRepository runtime = mock(NotificationRepository.class);
    private final MessageInstallationRepository installations = mock(MessageInstallationRepository.class);
    private final MetadataOwnerAuthorizationPort authority = mock(MetadataOwnerAuthorizationPort.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NotificationInstallationAutoConfiguration.class))
            .withBean(NotificationRepository.class, () -> runtime)
            .withBean(MessageInstallationRepository.class, () -> installations)
            .withBean(MetadataPublicationHeadRepository.class, () -> mock(MetadataPublicationHeadRepository.class))
            .withBean(MessageEventRuleMetadataSchema.class, () -> mock(MessageEventRuleMetadataSchema.class))
            .withBean(MessageRuleValidator.class, () -> mock(MessageRuleValidator.class))
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(OwnedMetadataChangeService.class, () -> mock(OwnedMetadataChangeService.class));

    @Test void missingFreshOwnerAuthorityDoesNotRegisterAnUnprotectedInstaller() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(MessageEventRuleInstallationService.class));
    }
    @Test void registersWithoutNativeIoOrOwnBeanConditions() {
        runner.withBean(MetadataOwnerAuthorizationPort.class, () -> authority).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(MessageEventRuleInstallationService.class);
            verifyNoInteractions(runtime, installations, authority);
        });
    }
}
