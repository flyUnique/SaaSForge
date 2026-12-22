package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.messaging.LocalMessageChannelPort;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class NotificationProviderBindingAutoConfigurationTest {
    @Test
    void registersOnlyWithNativePersistenceWithoutNeedingExternalProviders() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)).withConfiguration(AutoConfigurations.of(NotificationProviderBindingAutoConfiguration.class))
                .withBean(NotificationRepository.class, () -> mock(NotificationRepository.class))
                .withBean(MessageChannelPort.class, () -> new LocalMessageChannelPort(MessageChannel.INBOX))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(NotificationProviderBindingCatalog.class));
    }
    @Test
    void absentNativePersistenceDoesNotRegisterAnUnusableCatalog() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)).withConfiguration(AutoConfigurations.of(NotificationProviderBindingAutoConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(NotificationProviderBindingCatalog.class));
    }
    @Test
    void deploymentCanSupplyItsOwnAuthorizedNativeProviderCatalog() {
        var catalog = mock(NotificationProviderBindingCatalog.class);
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)).withConfiguration(AutoConfigurations.of(NotificationProviderBindingAutoConfiguration.class))
                .withBean(NotificationRepository.class, () -> mock(NotificationRepository.class))
                .withBean(NotificationProviderBindingCatalog.class, () -> catalog)
                .run(context -> assertThat(context.getBean(NotificationProviderBindingCatalog.class)).isSameAs(catalog));
    }
}
