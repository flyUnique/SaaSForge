package io.saasforge.notification.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.application.release.MessageTemplatePortableContent.ReferenceType;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.SmsProviderSendMode;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConfiguredNotificationTemplateReferenceCatalogTest {
    private final NotificationProviderBindingCatalog providers = mock(NotificationProviderBindingCatalog.class);
    private final SecurityContext caller = mock(SecurityContext.class);
    private final NativeMetadataOwner owner = new NativeMetadataOwner(MetadataScope.APP, 21L, null);
    private final NativeMetadataOwner global = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
    private final NotificationTemplateReferenceProperties properties = new NotificationTemplateReferenceProperties();
    private final io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort owners = mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
    private final ConfiguredNotificationTemplateReferenceCatalog catalog = new ConfiguredNotificationTemplateReferenceCatalog(providers, properties, owners);
    @org.junit.jupiter.api.BeforeEach void authorizedOriginalOwner() {
        when(owners.requireAllowed(caller, owner, "notification:message:read"))
                .thenReturn(new io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.Authorization(owner, null, false));
    }

    @Test void onlyExplicitTargetValuesWithExactSchemaAndCurrentNativeProviderAreCandidates() {
        var entry = new NotificationTemplateReferenceProperties.Entry(ReferenceType.PROVIDER_TEMPLATE, "target-42", "a".repeat(64), "sms", "1");
        properties.setEntries(List.of(entry));
        var provider = new NotificationProviderBindingCatalog.Definition(global, MessageChannel.SMS, "sms", "1", "b".repeat(64),
                Set.of(MessageContentFormat.PLAIN_TEXT), Set.of(SmsProviderSendMode.TEMPLATE_CODE));
        when(providers.findExact(caller, owner, MessageChannel.SMS, global, "sms", "1")).thenReturn(java.util.Optional.of(provider));
        assertThat(catalog.candidates(caller, owner, ReferenceType.PROVIDER_TEMPLATE, "a".repeat(64), 0, 20, "").items())
                .singleElement().satisfies(value -> {
                    assertThat(value.value()).isEqualTo("target-42");
                    assertThat(value.provider()).isEqualTo(provider);
                });
        assertThat(catalog.findExact(caller, owner, ReferenceType.PROVIDER_TEMPLATE, "c".repeat(64), entry.key())).isEmpty();
        when(providers.findExact(caller, owner, MessageChannel.SMS, global, "sms", "1")).thenReturn(java.util.Optional.empty());
        assertThat(catalog.findExact(caller, owner, ReferenceType.PROVIDER_TEMPLATE, "a".repeat(64), entry.key())).isEmpty();
        when(providers.findExact(caller, owner, MessageChannel.SMS, global, "sms", "1")).thenThrow(new IllegalArgumentException("revoked"));
        assertThatThrownBy(() -> catalog.findExact(caller, owner, ReferenceType.PROVIDER_TEMPLATE, "a".repeat(64), entry.key()))
                .hasMessage("revoked");
    }
    @Test void ambiguousOrFileReferencesCannotBeConfiguredAsEnvironmentValues() {
        var entry = new NotificationTemplateReferenceProperties.Entry(ReferenceType.SIGN_NAME, "target-sign", "a".repeat(64), "sms", "1");
        properties.setEntries(List.of(entry, entry));
        assertThatThrownBy(() -> catalog.candidates(caller, owner, ReferenceType.SIGN_NAME, "a".repeat(64), 0, 20, ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NotificationTemplateReferenceProperties.Entry(ReferenceType.INLINE_IMAGE, "file", "a".repeat(64), "sms", "1"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
