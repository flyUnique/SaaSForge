package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MessageProviderBindingResolverTest {
    private final NotificationProviderBindingCatalog catalog = mock(NotificationProviderBindingCatalog.class);
    private final MessageProviderBindingResolver resolver = new MessageProviderBindingResolver(catalog);
    private final ReleaseAccess access = access();
    private final NativeMetadataOwner global = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
    private final EnvironmentRequirement requirement = requirement();
    private final BindingValue.CodeReference reference = new BindingValue.CodeReference(BindingValue.Kind.MESSAGE_PROVIDER, global, "target-email", "1");

    @Test
    void runtimeGroupRoutingCannotBeReplacedWithASelectedTenantGroupAccount() {
        var tenant = BindingScopes.tenant(access).owner();
        var runtime = new NotificationProviderBindingCatalog.Definition(global, MessageChannel.DINGTALK, "DINGTALK_ROBOT", "runtime:1",
                "a".repeat(64), Set.of(MessageContentFormat.MARKDOWN), Set.of());
        var group = new NotificationProviderBindingCatalog.Definition(tenant, MessageChannel.DINGTALK, "group-a", "41:2",
                "b".repeat(64), Set.of(MessageContentFormat.MARKDOWN), Set.of());
        when(catalog.candidates(access.securityContext(), tenant, MessageChannel.DINGTALK, 0, 20, ""))
                .thenReturn(new NotificationProviderBindingCatalog.CandidatePage(List.of(runtime, group), null));
        String contract = "{\"schemaVersion\":1,\"channel\":\"DINGTALK\",\"contentFormat\":\"MARKDOWN\",\"providerSendMode\":null,\"routingMode\":\"RUNTIME_GROUP\"}";
        var requirement = new EnvironmentRequirement("runtime", "MESSAGE_PROVIDER", contract, new PortableArtifactJson().digest(contract));
        assertThat(resolver.candidates(BindingScopes.tenant(access), requirement, new CandidateQuery(0, 20, "")).items())
                .singleElement().satisfies(candidate -> assertThat(((BindingValue.CodeReference) candidate.value()).owner()).isEqualTo(global));
        when(catalog.findExact(access.securityContext(), tenant, MessageChannel.DINGTALK, tenant, group.code(), group.version())).thenReturn(Optional.of(group));
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.tenant(access), requirement,
                new BindingValue.CodeReference(BindingValue.Kind.MESSAGE_PROVIDER, tenant, group.code(), group.version())))
                .hasMessage("RELEASE_TARGET_MESSAGE_PROVIDER_UNAVAILABLE");
    }

    @Test
    void configuredProviderPinsNativeRevisionAndChangedConfigurationOrDisabledProviderInvalidatesIt() {
        when(catalog.findExact(access.securityContext(), BindingScopes.tenant(access).owner(), MessageChannel.EMAIL, global, "target-email", "1"))
                .thenReturn(Optional.of(definition("a".repeat(64))));
        var binding = resolver.resolve(BindingScopes.tenant(access), requirement, reference);
        assertThat(resolver.revalidate(BindingScopes.tenant(access), requirement, binding).valid()).isTrue();
        when(catalog.findExact(access.securityContext(), BindingScopes.tenant(access).owner(), MessageChannel.EMAIL, global, "target-email", "1"))
                .thenReturn(Optional.of(definition("b".repeat(64))));
        assertThat(resolver.revalidate(BindingScopes.tenant(access), requirement, binding).valid()).isFalse();
        when(catalog.findExact(access.securityContext(), BindingScopes.tenant(access).owner(), MessageChannel.EMAIL, global, "target-email", "1")).thenReturn(Optional.empty());
        assertThat(resolver.revalidate(BindingScopes.tenant(access), requirement, binding).valid()).isFalse();
    }

    @Test
    void unknownProviderOtherTenantAndUnsupportedContentFormatCannotResolve() {
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.tenant(access), requirement, new BindingValue.CodeReference(BindingValue.Kind.MESSAGE_PROVIDER,
                new NativeMetadataOwner(MetadataScope.TENANT, 21L, 99L), "group", "1"))).hasMessage("RELEASE_TARGET_MESSAGE_PROVIDER_OWNER_INVALID");
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.tenant(access), requirement, reference)).hasMessage("RELEASE_TARGET_MESSAGE_PROVIDER_UNAVAILABLE");
        when(catalog.findExact(access.securityContext(), BindingScopes.tenant(access).owner(), MessageChannel.EMAIL, global, "target-email", "1"))
                .thenReturn(Optional.of(new NotificationProviderBindingCatalog.Definition(global, MessageChannel.EMAIL, "target-email", "1", "a".repeat(64), Set.of(MessageContentFormat.PLAIN_TEXT), Set.of())));
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.tenant(access), requirement, reference)).hasMessage("RELEASE_TARGET_MESSAGE_PROVIDER_UNAVAILABLE");
    }

    @Test
    void candidatesCarryOnlyProviderReferencesAndKeepFilteredPagePosition() {
        when(catalog.candidates(access.securityContext(), BindingScopes.tenant(access).owner(), MessageChannel.EMAIL, 0, 20, "")).thenReturn(new NotificationProviderBindingCatalog.CandidatePage(
                List.of(definition("a".repeat(64))), null));
        assertThat(resolver.candidates(BindingScopes.tenant(access), requirement, new CandidateQuery(0, 20, "")).items())
                .singleElement().satisfies(c -> assertThat(c.value()).isEqualTo(reference));
    }
    private NotificationProviderBindingCatalog.Definition definition(String revision) {
        return new NotificationProviderBindingCatalog.Definition(global, MessageChannel.EMAIL, "target-email", "1", revision, Set.of(MessageContentFormat.HTML), Set.of());
    }
    private static EnvironmentRequirement requirement() {
        String json = "{\"schemaVersion\":1,\"channel\":\"EMAIL\",\"contentFormat\":\"HTML\",\"providerSendMode\":null,\"routingMode\":null}";
        return new EnvironmentRequirement("message-provider", "MESSAGE_PROVIDER", json, new PortableArtifactJson().digest(json));
    }
    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L), new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of("notification:message:read"), List.of(), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
