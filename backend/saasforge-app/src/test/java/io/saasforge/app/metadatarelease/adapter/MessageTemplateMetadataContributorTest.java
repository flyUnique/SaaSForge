package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.binding.MessageProviderBindingResolver;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.application.release.MessageTemplatePortableContent;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationTemplateReferenceCatalog;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MessageTemplateMetadataContributorTest {
    @Test void channelVersionPublicationHasNoIndependentRuntimeEnableOrDefaultControl() {
        var fixture = fixture();
        assertThat(fixture.contributor().runtimeImpact(fixture.access(), mock(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan.class)))
                .isEqualTo(io.saasforge.metadatarelease.core.application.RuntimeImpact.notApplicable());
        assertThat(fixture.contributor().restoreRuntimeImpact(fixture.access(), mock(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan.class), Map.of()))
                .isEqualTo(io.saasforge.metadatarelease.core.application.RuntimeImpact.notApplicable());
    }
    @Test void readingAnImmutableNativeDependencyRefreshesItsAuthorityWithoutReusingAnExpiredInstallationGate() {
        var fixture = fixture(); var access = fixture.access();
        var material = InstallationMaterial.create(91L, access.appId(), access.operationTenantId(), 92L, 1, fixture.artifact(), fixture.owner(),
                Map.of(), Map.of(fixture.binding().logicalKey(), fixture.binding()), Map.of(), access.actor(), access.actor(), fixture.clock().instant());
        when(fixture.service().prepare(any(), any(), any(), any())).thenAnswer(call -> new MessageTemplateInstallationService.Prepared(
                call.getArgument(1), call.getArgument(2), call.getArgument(3), access.appId(), access.operationTenantId()));
        var prepared = fixture.contributor().prepare(new InstallScope(access, 92L, 1), new InstallInput(material, Optional.empty()));
        when(fixture.materials().prepared(InstallationMaterialRepository.Scope.of(material), material.id())).thenReturn(Optional.of(prepared));
        var later = fixture.clock().instant().plusSeconds(700);
        when(fixture.clock().instant()).thenReturn(later);
        assertThat(prepared.state(fixture.clock().instant())).isEqualTo(PreparationState.CHECK_REQUIRED);
        assertThat(fixture.contributor().dependencyContent(access, prepared.reference(), MessageChannel.INBOX).bodyTemplate()).isEqualTo("Full body");
        verify(fixture.service(), never()).publish(any(), any(), any());
        when(fixture.providers().findExact(access.securityContext(), fixture.owner(), MessageChannel.INBOX,
                new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "LOCAL", "1")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> fixture.contributor().dependencyContent(access, prepared.reference(), MessageChannel.INBOX))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void preparationUsesCompleteNativeContentAndCurrentFrozenBindingsWithoutPublishingOrTouchingAuthorDrafts() {
        var fixture = fixture(); var artifact = fixture.artifact(); var access = fixture.access();
        var material = InstallationMaterial.create(91L, access.appId(), access.operationTenantId(), 92L, 1, artifact, fixture.owner(),
                Map.of(), Map.of(fixture.binding().logicalKey(), fixture.binding()), Map.of(), access.actor(), access.actor(), fixture.clock().instant());
        when(fixture.service().prepare(any(), any(), any(), any())).thenAnswer(call -> new MessageTemplateInstallationService.Prepared(
                call.getArgument(1), call.getArgument(2), call.getArgument(3), access.appId(), access.operationTenantId()));
        var prepared = fixture.contributor().prepare(new InstallScope(access, 92L, 1), new InstallInput(material, Optional.empty()));
        assertThat(prepared.state(fixture.clock().instant())).isEqualTo(PreparationState.READY);
        verify(fixture.service()).prepare(access.securityContext(), fixture.owner(), material.nativeReference(), fixture.definition());
        verify(fixture.service(), never()).publish(any(), any(), any());
        assertThat(fixture.contributor().validate(new InstallScope(access, 92L, 1), new MetadataValidationInput(artifact, Map.of(), Map.of())).valid()).isFalse();
        when(fixture.providers().findExact(access.securityContext(), fixture.owner(), MessageChannel.INBOX,
                new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "LOCAL", "1")).thenReturn(Optional.empty());
        assertThat(fixture.contributor().verify(new InstallScope(access, 92L, 1), prepared).valid()).isFalse();
    }
    @Test void dingTalkTemplatePreparationKeepsDynamicRecipientRoutingWithoutPinningAGroupAccount() {
        var fixture = fixture(MessageChannel.DINGTALK); var access = fixture.access();
        var material = InstallationMaterial.create(91L, access.appId(), access.operationTenantId(), 92L, 1, fixture.artifact(), fixture.owner(),
                Map.of(), Map.of(fixture.binding().logicalKey(), fixture.binding()), Map.of(), access.actor(), access.actor(), fixture.clock().instant());
        when(fixture.service().prepare(any(), any(), any(), any())).thenAnswer(call -> new MessageTemplateInstallationService.Prepared(
                call.getArgument(1), call.getArgument(2), call.getArgument(3), access.appId(), access.operationTenantId()));
        assertThat(fixture.contributor().prepare(new InstallScope(access, 92L, 1), new InstallInput(material, Optional.empty()))
                .state(fixture.clock().instant())).isEqualTo(PreparationState.READY);
        assertThat(fixture.artifact().environmentRequirements().getFirst().contractJson()).contains("RUNTIME_GROUP");
        verify(fixture.service()).prepare(access.securityContext(), fixture.owner(), material.nativeReference(), fixture.definition());
        verify(fixture.service(), never()).publish(any(), any(), any());
    }
    private Fixture fixture() {
        return fixture(MessageChannel.INBOX);
    }
    private Fixture fixture(MessageChannel channel) {
        var json = new PortableArtifactJson(); var clock = mock(Clock.class);
        when(clock.instant()).thenReturn(Instant.parse("2026-10-05T00:00:00Z"));
        var context = new SecurityContext(new TenantContext(9L, "operator", "PLATFORM", "Operator", 1), new AppContext(21L, "app-a", "App", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "User", "INTERNAL"), Set.of(),
                Set.of("notification:message:read", "notification:message:manage", "metadata-release:installation:install"), List.of(), "session");
        var access = new ReleaseAccess(21L, "app-a", 9L, new ReleaseActor(PrincipalType.SYS_USER, 42L, null), context);
        var owner = new NativeMetadataOwner(MetadataScope.APP, 21L, null); var global = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
        var service = mock(MessageTemplateInstallationService.class); var providers = mock(NotificationProviderBindingCatalog.class);
        var references = mock(NotificationTemplateReferenceCatalog.class); var owners = mock(MetadataOwnerAuthorizationPort.class);
        when(owners.requireAllowed(context, owner, "metadata-release:installation:install")).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, null, false));
        String providerCode = channel == MessageChannel.DINGTALK ? "DINGTALK_ROBOT" : "LOCAL";
        String providerVersion = channel == MessageChannel.DINGTALK ? "runtime:1" : "1";
        var target = new NotificationProviderBindingCatalog.Definition(global, channel, providerCode, providerVersion, "b".repeat(64), Set.of(MessageContentFormat.PLAIN_TEXT), Set.of());
        when(providers.findExact(context, owner, channel, global, providerCode, providerVersion)).thenReturn(Optional.of(target));
        var definition = new MessageTemplateDefinition("notice", "完整模板", List.of(channel), MessageType.OPERATIONS,
                MessageContentFormat.PLAIN_TEXT, "zh-CN", "Subject", "Full body", null, "{}", "{}");
        var portable = new MessageTemplatePortableContent().export(definition).content();
        var key = new ArtifactKey("MESSAGE_TEMPLATE", "APP", "app-a", null, "notice");
        var requirements = MessageTemplateReleaseContracts.requirements(key, "source", "1", definition, portable);
        var requirement = requirements.getFirst();
        var value = new BindingValue.CodeReference(BindingValue.Kind.MESSAGE_PROVIDER, global, providerCode, providerVersion);
        var resolved = new MessageProviderBindingResolver(providers).resolve(new BindingScope(access, owner, "metadata-release:installation:install"), requirement, value);
        var binding = new BindingSnapshot(88L, 1, requirement.logicalKey(), resolved, json.digestValue(resolved));
        var capabilities = List.of(MessageTemplateReleaseContracts.renderer());
        String payload = json.canonicalJson(portable);
        String digest = json.artifactDigest(key, "source", "1", 1, payload, List.of(), requirements, capabilities, List.of());
        var artifact = new PortableArtifact(new ArtifactRef(key, "source", "1", digest), 1, payload, List.of(), requirements, capabilities, List.of());
        var materials = mock(InstallationMaterialRepository.class);
        var contributor = new MessageTemplateMetadataContributor(service, mock(MessageTemplatePortableArtifactExporter.class), materials,
                providers, references, owners, json, new tools.jackson.databind.json.JsonMapper(), clock);
        return new Fixture(contributor, service, providers, artifact, definition, access, owner, binding, clock, materials);
    }
    private record Fixture(MessageTemplateMetadataContributor contributor, MessageTemplateInstallationService service,
            NotificationProviderBindingCatalog providers, PortableArtifact artifact, MessageTemplateDefinition definition, ReleaseAccess access,
            NativeMetadataOwner owner, BindingSnapshot binding, Clock clock, InstallationMaterialRepository materials) { }
}
