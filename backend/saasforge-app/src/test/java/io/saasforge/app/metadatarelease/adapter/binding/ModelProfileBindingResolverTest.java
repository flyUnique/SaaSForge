package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ModelProfileBindingResolverTest {
    private final AiModelProfileRegistry profiles = mock(AiModelProfileRegistry.class);
    private final AiModelProfileCapabilityResolver capabilities = mock(AiModelProfileCapabilityResolver.class);
    private final io.saasforge.ai.port.AiModelDeploymentRevisionPort deployments = mock(io.saasforge.ai.port.AiModelDeploymentRevisionPort.class);
    private final AiModelProfileCatalogRepository catalog = mock(AiModelProfileCatalogRepository.class);
    private final AiModelProvider provider = mock(AiModelProvider.class);
    private final AiModelProfile profile = new AiModelProfile("analysis", "target-provider", "target-model", 16000, 2000,
            Set.of(AiInputModality.TEXT, AiInputModality.IMAGE), 4096, 8192);
    private final ModelProfileBindingResolver resolver = new ModelProfileBindingResolver(profiles, capabilities, deployments, catalog);
    private final EnvironmentRequirement requirement = requirement();

    @BeforeEach
    void prepare() {
        when(deployments.revision(21L, 11L, "analysis")).thenReturn("d".repeat(64));
        when(profiles.listAvailable(21L)).thenReturn(List.of(profile));
        when(provider.providerCode()).thenReturn("target-provider");
        doReturn(new AiResolvedModelProfile(profile, provider,
                Set.of(AiProviderCapability.NATIVE_TOOL_CALLING, AiProviderCapability.MULTI_MESSAGE))).when(capabilities).resolve(21L, "analysis");
    }

    @Test
    void nativeResourceRevisionUsesTheSameDeploymentFactsAndPermission() throws Exception {
        var allowed = access(Set.of("ai:use-case:read"));
        var selected = resolver.candidates(BindingScopes.app(allowed), requirement, new CandidateQuery(0, 20, "")).items().getFirst();
        assertThat(resolver.currentRevision(allowed, "analysis")).isEqualTo(selected.targetConfigRevision());
        when(deployments.revision(21L, 11L, "analysis")).thenReturn("e".repeat(64));
        assertThat(resolver.currentRevision(allowed, "analysis")).isNotEqualTo(selected.targetConfigRevision());
        assertThatThrownBy(() -> resolver.currentRevision(access(Set.of()), "analysis"))
                .hasMessage("RELEASE_TARGET_MODEL_DENIED");
    }

    @Test
    void choosesRegisteredCompatibleTargetModelAndCapturesConfigurationDigest() {
        var candidate = resolver.candidates(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement, new CandidateQuery(0, 20, "")).items().getFirst();
        var value = (BindingValue.CodeReference) candidate.value();
        assertThat(value.owner()).isEqualTo(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null));
        assertThat(value.code()).isEqualTo("analysis");
        assertThat(value.version()).matches("[0-9a-f]{64}");
        var binding = resolver.resolve(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement, value);
        assertThat(resolver.revalidate(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement, binding).valid()).isTrue();
    }

    @Test
    void doesNotAccessDeploymentConfigurationWithoutNativePermission() {
        assertThatThrownBy(() -> resolver.candidates(BindingScopes.app(access(Set.of())), requirement, new CandidateQuery(0, 20, "")))
                .hasMessage("RELEASE_TARGET_MODEL_DENIED");
        verifyNoInteractions(profiles, capabilities, deployments, catalog);
    }

    @Test
    void rejectsMissingNativeCapabilitiesAndChangedTargetProfile() {
        var value = resolver.candidates(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement, new CandidateQuery(0, 20, "")).items().getFirst().value();
        var binding = resolver.resolve(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement, value);
        doReturn(new AiResolvedModelProfile(profile, provider, Set.of(AiProviderCapability.MULTI_MESSAGE))).when(capabilities).resolve(21L, "analysis");
        assertThat(resolver.revalidate(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement, binding).valid()).isFalse();
        assertThat(resolver.candidates(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement, new CandidateQuery(0, 20, "")).items()).isEmpty();
    }

    @Test
    void deploymentRevisionChangeInvalidatesSelectedProfile() {
        var value = resolver.candidates(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement, new CandidateQuery(0, 20, "")).items().getFirst().value();
        var binding = resolver.resolve(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement, value);
        when(deployments.revision(21L, 11L, "analysis")).thenReturn("e".repeat(64));
        assertThat(resolver.revalidate(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement, binding).valid()).isFalse();
    }

    @Test
    void rejectsFakeOwnerAndSourceFingerprintBeforeInstallation() {
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement,
                new BindingValue.CodeReference(BindingValue.Kind.MODEL_PROFILE, new NativeMetadataOwner(MetadataScope.APP, 99L, null), "analysis", "a".repeat(64))))
                .hasMessage("RELEASE_TARGET_MODEL_OWNER_INVALID");
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement,
                new BindingValue.CodeReference(BindingValue.Kind.MODEL_PROFILE, new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "analysis", "a".repeat(64))))
                .hasMessage("RELEASE_TARGET_MODEL_REVISION_MISMATCH");
    }

    @Test
    void missingTargetDeploymentIsFilteredInsteadOfFailingTheWholeCandidatePage() {
        when(deployments.revision(21L, 11L, "analysis")).thenThrow(new IllegalArgumentException("AI_DEPLOYMENT_UNAVAILABLE"));
        assertThat(resolver.candidates(BindingScopes.app(access(Set.of("ai:use-case:read"))), requirement, new CandidateQuery(0, 20, "")).items()).isEmpty();
    }

    private static EnvironmentRequirement requirement() {
        var json = new PortableArtifactJson();
        String contract = json.canonicalJson(Map.of("schemaVersion", 1, "inputModalities", List.of("TEXT"),
                "requiredCapabilities", List.of("NATIVE_TOOL_CALLING"), "minimumInputTokens", 8000, "minimumOutputTokens", 1000));
        return new EnvironmentRequirement("model:analysis", "MODEL_PROFILE", contract, json.digest(contract));
    }

    private static ReleaseAccess access(Set<String> permissions) {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 1L, "operator", "INTERNAL"), Set.of(), permissions, List.of(), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 1L, null), context);
    }
}
