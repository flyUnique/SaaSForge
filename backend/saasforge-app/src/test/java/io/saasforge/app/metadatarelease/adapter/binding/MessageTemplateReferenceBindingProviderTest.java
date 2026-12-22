package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.app.metadatarelease.adapter.MessageTemplateReleaseContracts;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.notification.application.release.MessageTemplatePortableContent.ReferenceType;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationTemplateReferenceCatalog;
import io.saasforge.notification.port.SmsProviderSendMode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MessageTemplateReferenceBindingProviderTest {
    @Test void businessReferenceUsesOnlyExactNativeTargetCatalogAndFreezesCurrentProviderEvidence() {
        var catalog = mock(NotificationTemplateReferenceCatalog.class);
        var provider = new MessageTemplateReferenceBindingProvider(ReferenceType.PROVIDER_TEMPLATE, catalog);
        var access = mock(ReleaseAccess.class); var owner = new NativeMetadataOwner(MetadataScope.APP, 21L, null);
        when(access.appId()).thenReturn(21L);
        var scope = new BindingScope(access, owner, "metadata-release:binding:read");
        var json = new PortableArtifactJson();
        var contract = json.canonicalJson(Map.of("schemaVersion", 1, "namespace", provider.namespace(), "schemaDigest", "a".repeat(64)));
        var requirement = new EnvironmentRequirement("template", "BUSINESS_REFERENCE", contract, json.digest(contract));
        var current = new NotificationTemplateReferenceCatalog.Definition(ReferenceType.PROVIDER_TEMPLATE, "target", "a".repeat(64),
                new NotificationProviderBindingCatalog.Definition(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), MessageChannel.SMS, "sms", "1",
                        "b".repeat(64), Set.of(MessageContentFormat.PLAIN_TEXT), Set.of(SmsProviderSendMode.TEMPLATE_CODE)), "c".repeat(64));
        when(catalog.findExact(access.securityContext(), owner, ReferenceType.PROVIDER_TEMPLATE, "a".repeat(64), current.key())).thenReturn(Optional.of(current));
        assertThat(provider.resolve(scope, requirement, current.key())).hasValueSatisfying(value -> {
            assertThat(value.key()).isEqualTo(current.key()); assertThat(value.targetConfigRevision()).isEqualTo("c".repeat(64));
        });
        when(catalog.candidates(access.securityContext(), owner, ReferenceType.PROVIDER_TEMPLATE, "a".repeat(64), 0, 20, ""))
                .thenReturn(new NotificationTemplateReferenceCatalog.CandidatePage(List.of(current), null));
        assertThat(provider.candidates(scope, requirement, new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(0, 20, "")).items())
                .singleElement().satisfies(value -> assertThat(value.schemaDigest()).isEqualTo("a".repeat(64)));
        assertThat(provider.resolve(scope, requirement, "source-unregistered")).isEmpty();
        var wrong = json.canonicalJson(Map.of("schemaVersion", 1, "namespace", MessageTemplateReleaseContracts.namespace(ReferenceType.SIGN_NAME), "schemaDigest", "a".repeat(64)));
        assertThatThrownBy(() -> provider.resolve(scope, new EnvironmentRequirement("template", "BUSINESS_REFERENCE", wrong, json.digest(wrong)), "target"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
