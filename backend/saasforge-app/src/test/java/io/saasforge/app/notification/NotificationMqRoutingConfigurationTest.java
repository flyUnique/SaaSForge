package io.saasforge.app.notification;

import io.saasforge.app.notification.messaging.MessagingNotificationDeliveryTargetCatalog;
import io.saasforge.app.notification.messaging.NotificationMqRoutingConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.messaging.asynctask.port.ConfiguredAsyncJobTargetProvider;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.port.config.MessagingBindingReferenceContributor;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog.DefaultSelection;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog.DefaultState;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.application.NotificationConfiguredRouteQuery;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.port.NotificationDeliveryRouting;
import io.saasforge.notification.port.NotificationDeliveryTargetCatalog;
import io.saasforge.notification.port.NotificationMqRuleReferences;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationMqRoutingConfigurationTest {
    private static final MessagingBindingUseCatalog.Target TARGET = new MessagingBindingUseCatalog.Target("primary", "Primary", "KAFKA", "jobs");
    private final MessagingBindingUseCatalog catalog = mock(MessagingBindingUseCatalog.class);
    private final MessagingTargetResolver targets = mock(MessagingTargetResolver.class);

    private ApplicationContextRunner base() {
        return new ApplicationContextRunner().withUserConfiguration(NotificationMqRoutingConfiguration.class)
                .withBean(MessagingTargetResolver.class, () -> targets)
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .withBean(PortableArtifactJson.class, PortableArtifactJson::new)
                .withBean(NotificationRepository.class, () -> mock(NotificationRepository.class))
                .withBean(io.saasforge.notification.port.NotificationHttpRepository.class, () -> mock(io.saasforge.notification.port.NotificationHttpRepository.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(MetadataRevisionRepository.class, () -> mock(MetadataRevisionRepository.class))
                .withBean(MetadataPublicationHeadRepository.class, () -> mock(MetadataPublicationHeadRepository.class))
                .withBean(MessageEventRuleMetadataSchema.class, () -> new MessageEventRuleMetadataSchema(new MetadataSnapshotCodec()))
                .withBean(NotificationMqRuleReferences.class, () -> (app, code) -> false);
    }
    private MessagingNotificationDeliveryTargetCatalog adapter(DefaultSelection selection) {
        when(catalog.defaultSelection(11L, "async-job")).thenReturn(selection);
        when(catalog.page(any(), eq("async-job"), isNull(), anyInt(), anyInt())).thenReturn(new MessagingPage<>(List.of(TARGET), 1, 1, 20));
        when(catalog.find(any(), eq("async-job"), eq("primary"))).thenReturn(Optional.of(TARGET));
        return new MessagingNotificationDeliveryTargetCatalog(catalog, targets);
    }
    @Test void routingExtensionsAssembleWithoutTheNotificationSchedulingServiceOrBrokerSettings() {
        base().withBean(MessagingBindingUseCatalog.class, () -> catalog).run(context ->
                assertThat(context).hasNotFailed().hasSingleBean(NotificationDeliveryTargetCatalog.class)
                        .hasSingleBean(NotificationDeliveryRouting.class).hasSingleBean(NotificationConfiguredRouteQuery.class)
                        .hasSingleBean(ConfiguredAsyncJobTargetProvider.class).hasSingleBean(MessagingBindingReferenceContributor.class));
    }
    @Test void missingAppCatalogCannotInstallAThreadFallback() {
        base().run(context -> assertThat(context).hasFailed());
    }
    @Test void aThreadPreviewWithoutADefaultStillAllowsSelectingANamedMqTarget() {
        var adapter = adapter(new DefaultSelection(DefaultState.UNCONFIGURED, null, null));
        var result = adapter.options(MessagingNotificationDeliveryRoutingTest.context(11L), null, 1, 20);
        assertThat(result.mode()).isEqualTo("THREAD");
        assertThat(result.defaultState()).isEqualTo("UNCONFIGURED");
        assertThat(result.canSelectTarget()).isTrue();
        assertThat(result.items()).extracting(NotificationDeliveryTargetCatalog.Target::code).containsExactly("primary");
        assertThat(adapter.options(MessagingNotificationDeliveryRoutingTest.context(11L), null, 1, 20, "primary").mode()).isEqualTo("MQ");
    }
    @Test void defaultAvailabilityDoesNotRequireNamedTargetUsePermission() {
        var adapter = adapter(new DefaultSelection(DefaultState.AVAILABLE, "primary", TARGET));
        var original = MessagingNotificationDeliveryRoutingTest.context(11L);
        var user = new SecurityContext(original.tenantContext(), original.appContext(), original.actor(), Set.of(), Set.of("notification:message:manage"), List.of(), "default");
        var result = adapter.options(user, null, 1, 20);
        assertThat(result.mode()).isEqualTo("MQ");
        assertThat(result.defaultState()).isEqualTo("AVAILABLE");
        assertThat(result.defaultAvailable()).isTrue();
        assertThat(result.canSelectTarget()).isFalse();
        assertThat(result.items()).isEmpty();
    }
    @Test void anUnavailableDefaultDoesNotBlockAnExplicitDifferentTarget() {
        var adapter = adapter(new DefaultSelection(DefaultState.UNAVAILABLE, "disabled-default", null));
        var user = MessagingNotificationDeliveryRoutingTest.context(11L);
        var result = adapter.options(user, null, 1, 20, "primary");
        assertThat(result.mode()).isEqualTo("MQ");
        assertThat(result.defaultState()).isEqualTo("UNAVAILABLE");
        assertThat(result.defaultAvailable()).isFalse();
        assertThat(result.selectedTarget().code()).isEqualTo("primary");
        assertThatThrownBy(() -> adapter.requireSelection(user, null)).isInstanceOf(NotificationException.class);
    }
    @Test void readFailureCannotBePresentedAsAnUnconfiguredThreadRoute() {
        var adapter = adapter(new DefaultSelection(DefaultState.UNCONFIGURED, null, null));
        when(catalog.defaultSelection(11L, "async-job")).thenThrow(new IllegalStateException("database unavailable"));
        assertThatThrownBy(() -> adapter.options(MessagingNotificationDeliveryRoutingTest.context(11L), null, 1, 20)).hasMessageContaining("database unavailable");
    }
    @Test void previewDoesNotAcquireTheAdmissionWriteLockAndLegacyModeCannotOverrideIt() {
        adapter(new DefaultSelection(DefaultState.UNCONFIGURED, null, null));
        when(catalog.lockDefaultSelection(11L, "async-job")).thenThrow(new AssertionError("preview is read-only"));
        base().withBean(MessagingBindingUseCatalog.class, () -> catalog).withPropertyValues("saasforge.notification.delivery.trigger-mode=MQ").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(NotificationDeliveryTargetCatalog.class).options(MessagingNotificationDeliveryRoutingTest.context(11L), null, 1, 20).mode()).isEqualTo("THREAD");
        });
    }
}
