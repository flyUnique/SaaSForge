package io.saasforge.notification.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import io.saasforge.notification.adapter.channel.email.SmtpEmailMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.RoutingSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsGateway;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsProperties;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsSender;
import io.saasforge.notification.adapter.messaging.LocalMessageChannelPort;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Target;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConfiguredNotificationProviderBindingCatalogTest {
    private static final NativeMetadataOwner RESOURCE_OWNER = new NativeMetadataOwner(MetadataScope.TENANT, 21L, 11L);
    private final SecurityContext access = new SecurityContext(new TenantContext(11L, "ops", "INTERNAL", "Ops", 1L),
            new AppContext(21L, "saasforge", "SaaSForge", 1L), new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
            Set.of(), Set.of("notification:message:read"), List.of(), "trace");
    private final NativeMetadataOwner global = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);

    @Test
    void localPlaceholdersAreUnavailableExceptTheActualInboxAndNoProviderSendIsAttempted() {
        var catalog = catalog(List.of(new LocalMessageChannelPort(MessageChannel.INBOX), new LocalMessageChannelPort(MessageChannel.EMAIL),
                new LocalMessageChannelPort(MessageChannel.SMS), new LocalMessageChannelPort(MessageChannel.DINGTALK)), null);
        assertThat(catalog.candidates(access, RESOURCE_OWNER, MessageChannel.INBOX, 0, 20, "").items()).hasSize(1);
        for (var channel : List.of(MessageChannel.EMAIL, MessageChannel.SMS, MessageChannel.DINGTALK))
            assertThat(catalog.candidates(access, RESOURCE_OWNER, channel, 0, 20, "").items()).isEmpty();
    }

    @Test
    void onlyTheSelectedRuntimeAdapterAndValidEnabledSmtpConfigurationAreAdvertised() {
        var properties = new EmailChannelProperties();
        properties.setEnabled(true);
        properties.setOwnerScope(MetadataScope.GLOBAL);
        properties.setConnectionId(1L);
        var smtp = mock(SmtpEmailMessageChannelPort.class);
        when(smtp.channel()).thenReturn(MessageChannel.EMAIL);
        when(smtp.isCredentialReady()).thenReturn(true);
        var catalog = catalog(List.of(smtp), properties);
        var definition = catalog.candidates(access, RESOURCE_OWNER, MessageChannel.EMAIL, 0, 20, "").items().getFirst();
        assertThat(catalog.findExact(access, RESOURCE_OWNER, MessageChannel.EMAIL, global, definition.code(), definition.version())).contains(definition);
        assertThat(definition.toString()).doesNotContain(properties.getHost());
        properties.setHost("target-smtp.example");
        assertThat(catalog.findExact(access, RESOURCE_OWNER, MessageChannel.EMAIL, global, definition.code(), definition.version()).orElseThrow().configurationRevision())
                .isNotEqualTo(definition.configurationRevision());
        properties.setEnabled(false);
        assertThat(catalog.findExact(access, RESOURCE_OWNER, MessageChannel.EMAIL, global, definition.code(), definition.version())).isEmpty();
        properties.setEnabled(true);
        when(smtp.isCredentialReady()).thenReturn(false);
        assertThat(catalog.candidates(access, RESOURCE_OWNER, MessageChannel.EMAIL, 0, 20, "").items()).isEmpty();
        when(smtp.isCredentialReady()).thenReturn(true);
        assertThat(catalog(List.of(new LocalMessageChannelPort(MessageChannel.EMAIL), smtp), properties)
                .candidates(access, RESOURCE_OWNER, MessageChannel.EMAIL, 0, 20, "").items()).isEmpty();
    }

    @Test
    void foreignOwnerAndOversizedPagesAreRejectedWithoutFallingBackToGlobal() {
        var catalog = catalog(List.of(new LocalMessageChannelPort(MessageChannel.INBOX)), null);
        assertThatThrownBy(() -> catalog.findExact(access, RESOURCE_OWNER, MessageChannel.INBOX, new NativeMetadataOwner(MetadataScope.TENANT, 22L, 11L), "local-inbox", "1"))
                .hasMessage("MESSAGE_PROVIDER_OWNER_DENIED");
        assertThatThrownBy(() -> catalog.candidates(access, RESOURCE_OWNER, MessageChannel.INBOX, 0, 101, ""))
                .hasMessage("MESSAGE_PROVIDER_PAGE_INVALID");
    }

    @Test
    void smsCandidatesRequireTheRealRegisteredSenderAndPreserveItsSendingMode() {
        var props = new io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsProperties();
        props.setEnabled(true); props.setSecretId("test-secret-id"); props.setSecretKey("test-secret-key"); props.setSdkAppId("target-app");
        var gateway = mock(TencentCloudSmsGateway.class);
        when(gateway.legacyAvailable()).thenReturn(true);
        var sender = new TencentCloudSmsSender(new TencentCloudSmsMessageChannelPort(props, gateway));
        var router = new io.saasforge.notification.adapter.channel.sms.RoutingSmsMessageChannelPort("sms-router", List.of(), List.of(sender));
        var catalog = new ConfiguredNotificationProviderBindingCatalog(mock(NotificationRepository.class), null, List.of(router), List.of(sender), null, props, null, org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class));
        assertThat(catalog.candidates(access, RESOURCE_OWNER, MessageChannel.SMS, 0, 20, "").items()).singleElement().satisfies(d -> {
            assertThat(d.code()).isEqualTo("TENCENT_CLOUD");
            assertThat(d.supportedSendModes()).containsExactly(io.saasforge.notification.port.SmsProviderSendMode.TEMPLATE_CODE);
            assertThat(d.toString()).doesNotContain("test-secret-id", "test-secret-key", "target-app");
        });
        assertThat(new ConfiguredNotificationProviderBindingCatalog(mock(NotificationRepository.class), null, List.of(router), List.of(), null, props, null, org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .candidates(access, RESOURCE_OWNER, MessageChannel.SMS, 0, 20, "").items()).isEmpty();
    }

    @Test
    void managedTencentWithoutAnActiveBindingIsAbsentAndNeverValidatesLegacySecrets() {
        var properties = new TencentCloudSmsProperties();
        properties.setEnabled(true);
        var gateway = mock(TencentCloudSmsGateway.class);
        when(gateway.managed()).thenReturn(true);
        when(gateway.managedTarget()).thenReturn(new Target(URI.create("https://sms.tencentcloudapi.com"),
                "ap-guangzhou", "registered-tencent", "1400123456", "Fixture", null));
        var sender = new TencentCloudSmsSender(new TencentCloudSmsMessageChannelPort(properties, gateway));
        var router = new RoutingSmsMessageChannelPort("sms-router", List.of(), List.of(sender));
        var catalog = new ConfiguredNotificationProviderBindingCatalog(mock(NotificationRepository.class), null,
                List.of(router), List.of(sender), null, properties, null,
                mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class));
        assertThat(catalog.candidates(access, RESOURCE_OWNER, MessageChannel.SMS, 0, 20, "").items()).isEmpty();
    }

    @Test
    void dingTalkRuntimeRoutingIsAvailableToAppOwnersWithoutSelectingOrReadingAGroupAccount() {
        var repository = mock(NotificationRepository.class);
        var credentials = mock(io.saasforge.notification.port.DingTalkRobotCredentialPort.class);
        var port = mock(io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotMessageChannelPort.class);
        when(port.channel()).thenReturn(MessageChannel.DINGTALK);
        when(port.providerCode()).thenReturn("DINGTALK_ROBOT");
        var catalog = new ConfiguredNotificationProviderBindingCatalog(repository, credentials, List.of(port), List.of(), null, null, null,
                mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class));
        var app = new NativeMetadataOwner(MetadataScope.APP, 21L, null);
        var page = catalog.candidates(access, app, MessageChannel.DINGTALK, 0, 20, "");
        assertThat(page.items()).singleElement().satisfies(definition -> {
            assertThat(definition.owner()).isEqualTo(global);
            assertThat(definition.code()).isEqualTo("DINGTALK_ROBOT");
            assertThat(definition.version()).isEqualTo("runtime:1");
            assertThat(catalog.findExact(access, app, MessageChannel.DINGTALK, global, definition.code(), definition.version())).contains(definition);
        });
        assertThat(catalog.candidates(access, app, MessageChannel.DINGTALK, 1, 20, "").items()).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(repository, credentials);
        assertThat(new ConfiguredNotificationProviderBindingCatalog(repository, null, List.of(port), List.of(), null, null, null,
                mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .candidates(access, app, MessageChannel.DINGTALK, 0, 20, "").items()).isEmpty();
    }

    @Test
    void dingTalkUsesExactNativeAccountAndRejectsCrossOwnerRowsAndMissingCredentials() {
        var repository = mock(NotificationRepository.class);
        var credentials = mock(io.saasforge.notification.port.DingTalkRobotCredentialPort.class);
        var port = mock(io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotMessageChannelPort.class);
        when(port.channel()).thenReturn(MessageChannel.DINGTALK);
        var catalog = new ConfiguredNotificationProviderBindingCatalog(repository, credentials, List.of(port), List.of(), null, null, null, org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class));
        var now = java.time.Instant.parse("2026-10-03T00:00:00Z");
        var account = new io.saasforge.notification.domain.MessageChannelAccount(41L, 21L, 11L, MessageChannel.DINGTALK, "target-group", "Group",
                null, null, 0, io.saasforge.notification.domain.MessageChannelAccountStatus.ENABLED, "{}", "secret://target", null, null, null, null, now, now, 2L);
        when(repository.findChannelAccountByProviderCode(21L, 11L, MessageChannel.DINGTALK, "target-group")).thenReturn(java.util.Optional.of(account));
        when(credentials.readyPolicy(account)).thenReturn(
                new io.saasforge.notification.port.DingTalkRobotCredentialPort.NativePolicy(1L, "41:2", "a".repeat(64)));
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, 21L, 11L);
        var definition = catalog.findExact(access, RESOURCE_OWNER, MessageChannel.DINGTALK, owner, "target-group", "41:2").orElseThrow();
        assertThat(definition.toString()).doesNotContain("test-secret", "secret://target", "dingtalk.example");
        when(credentials.readyPolicy(account)).thenReturn(null);
        assertThat(catalog.findExact(access, RESOURCE_OWNER, MessageChannel.DINGTALK, owner, "target-group", "41:2")).isEmpty();
        var foreign = new io.saasforge.notification.domain.MessageChannelAccount(41L, 22L, 11L, MessageChannel.DINGTALK, "target-group", "Group",
                null, null, 0, io.saasforge.notification.domain.MessageChannelAccountStatus.ENABLED, "{}", "secret://target", null, null, null, null, now, now, 2L);
        when(repository.findChannelAccountByProviderCode(21L, 11L, MessageChannel.DINGTALK, "target-group")).thenReturn(java.util.Optional.of(foreign));
        assertThat(catalog.findExact(access, RESOURCE_OWNER, MessageChannel.DINGTALK, owner, "target-group", "41:2")).isEmpty();
    }

    private ConfiguredNotificationProviderBindingCatalog catalog(List<io.saasforge.notification.port.MessageChannelPort> ports, EmailChannelProperties email) {
        return new ConfiguredNotificationProviderBindingCatalog(mock(NotificationRepository.class), null, ports, List.of(), email, null, null, org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class));
    }
}
