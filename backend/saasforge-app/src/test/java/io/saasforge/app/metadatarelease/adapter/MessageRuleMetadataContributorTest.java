package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema.Content;
import io.saasforge.notification.application.MessageEventRuleInstallationService;
import io.saasforge.notification.application.release.MessageRuleCapabilityCatalog;
import io.saasforge.notification.application.release.MessageRulePortableContent;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MessageRuleMetadataContributorTest {
    @Test void completeNativeRulePreparationUsesTheOriginalOwnerAndNeverPublishesOrSavesAnAuthorDraft() {
        var json = new PortableArtifactJson(); var codec = new MessageRulePortableContent(List.of());
        var nativeService = mock(MessageEventRuleInstallationService.class); var capabilities = mock(MessageRuleCapabilityCatalog.class);
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        var context = new SecurityContext(new TenantContext(9L, "operator", "PLATFORM", "Operator", 1), new AppContext(21L, "app-a", "App", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "User", "INTERNAL"), Set.of(),
                Set.of("notification:message:read", "notification:message:manage", "metadata-release:installation:install"), List.of(), "session");
        var access = new ReleaseAccess(21L, "app-a", 9L, new ReleaseActor(PrincipalType.SYS_USER, 42L, null), context);
        var owner = new NativeMetadataOwner(MetadataScope.APP, 21L, null);
        when(authority.requireAllowed(context, owner, "metadata-release:installation:install"))
                .thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, null, false));
        var nativeContent = new Content("notice", "Full native rule", MessageTriggerKey.event("generic.changed", 1), 321,
                "{}", "[]", "[]", "[]", "{\"rateLimitSeconds\":17}", "{}", null, null, null);
        var portable = codec.export(nativeContent).content();
        when(capabilities.require(nativeContent.triggerKey(), portable)).thenReturn(List.of());
        String payload = json.canonicalJson(new MessageRuleReleaseContent(portable, true, Map.of()));
        var key = new ArtifactKey("MESSAGE_EVENT_RULE", "APP", "app-a", null, "notice");
        var digest = json.artifactDigest(key, "source", "1", 1, payload, List.of(), List.of(), List.of(), List.of());
        var artifact = new PortableArtifact(new ArtifactRef(key, "source", "1", digest), 1, payload, List.of(), List.of(), List.of(), List.of());
        var clock = Clock.fixed(Instant.parse("2026-10-05T00:00:00Z"), ZoneOffset.UTC);
        var material = InstallationMaterial.create(91L, 21L, 9L, 92L, 1, artifact, owner, Map.of(), Map.of(), Map.of(), access.actor(), access.actor(), clock.instant());
        when(nativeService.prepare(any(), any(), any(), any(), any(Boolean.class), any())).thenAnswer(call -> new MessageEventRuleInstallationService.Prepared(
                call.getArgument(1), call.getArgument(2), call.getArgument(3), call.getArgument(4), access.appId(), access.operationTenantId()));
        var contributor = new MessageRuleMetadataContributor(nativeService, new MessageEventRuleMetadataSchema(new MetadataSnapshotCodec()),
                mock(MessageTemplateMetadataContributor.class), mock(MessageRulePortableArtifactExporter.class), mock(InstallationMaterialRepository.class),
                codec, capabilities, List.of(), authority, json, new tools.jackson.databind.json.JsonMapper(), clock);
        var prepared = contributor.prepare(new InstallScope(access, 92L, 1), new InstallInput(material, Optional.empty()));
        assertThat(prepared.state(clock.instant())).isEqualTo(PreparationState.READY);
        assertThat(contributor.verify(new InstallScope(access, 92L, 1), prepared).valid()).isTrue();
        verify(nativeService, never()).publish(any(), any(), any());
        when(authority.requireAllowed(context, owner, "metadata-release:installation:install")).thenThrow(new IllegalArgumentException("OWNER_REVOKED"));
        assertThat(contributor.verify(new InstallScope(access, 92L, 1), prepared).valid()).isFalse();
    }
}
