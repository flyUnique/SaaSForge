package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.ai.adapter.config.CatalogAiModelProfileRegistry;
import io.saasforge.ai.application.DefaultAiModelProfileCapabilityResolver;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfileSettings;
import io.saasforge.ai.port.AiModelDeploymentRevisionPort;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.BindingCandidate;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Exercises native binding with the effective catalog rather than a permissive profile mock. */
class ManagedModelProfileBindingResolverTest {
    private static final Long FIRST_APP = 21L;
    private static final Long SECOND_APP = 22L;
    private static final String CODE = "analysis";
    private static final Instant CREATED_AT = Instant.parse("2026-10-15T00:00:00Z");
    private static final CandidateQuery QUERY = new CandidateQuery(0, 20, "");
    private final AiModelProfileCatalogRepository catalog = mock(AiModelProfileCatalogRepository.class);
    private final AiModelDeploymentRevisionPort deployments = mock(AiModelDeploymentRevisionPort.class);
    private final AiModelProvider provider = mock(AiModelProvider.class);
    private final AiProperties properties = new AiProperties();
    private final EnvironmentRequirement requirement = requirement();
    private ModelProfileBindingResolver resolver;

    @BeforeEach
    void prepare() {
        properties.setProvider("unified-gateway");
        when(provider.providerCode()).thenReturn("unified-gateway");
        when(provider.capabilities()).thenReturn(Set.of(AiProviderCapability.NATIVE_TOOL_CALLING));
        when(deployments.revision(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.eq(11L), org.mockito.ArgumentMatchers.eq(CODE))).thenReturn("d".repeat(64));
        var profiles = new CatalogAiModelProfileRegistry(catalog, properties);
        var capabilities = new DefaultAiModelProfileCapabilityResolver(profiles, List.of(provider));
        resolver = new ModelProfileBindingResolver(profiles, capabilities, deployments, catalog);
    }

    @Test
    void sameCodeInTwoAppsRetainsItsOwnOwnerAndRevisionEvenWithIdenticalSettings() {
        available(managed(FIRST_APP, "same-model", true, 1L));
        available(managed(SECOND_APP, "same-model", true, 1L));

        var first = candidate(FIRST_APP);
        var second = candidate(SECOND_APP);

        assertThat(first.value()).isInstanceOfSatisfying(BindingValue.CodeReference.class, value -> {
            assertThat(value.owner()).isEqualTo(new NativeMetadataOwner(MetadataScope.APP, FIRST_APP, null));
            assertThat(value.code()).isEqualTo(CODE);
        });
        assertThat(second.value()).isInstanceOfSatisfying(BindingValue.CodeReference.class, value ->
                assertThat(value.owner()).isEqualTo(new NativeMetadataOwner(MetadataScope.APP, SECOND_APP, null)));
        assertThat(first.targetConfigRevision()).isNotEqualTo(second.targetConfigRevision());
        assertThat(resolver.currentRevision(scope(FIRST_APP).access(), CODE)).isEqualTo(first.targetConfigRevision());
        assertThat(resolver.currentRevision(scope(SECOND_APP).access(), CODE)).isEqualTo(second.targetConfigRevision());
        verify(catalog).list(FIRST_APP);
        verify(catalog).list(SECOND_APP);
    }

    @Test
    void rejectsOtherAppsBindingBeforeReadingItsModelDeployment() {
        available(managed(FIRST_APP, "first-model", true, 1L));
        available(managed(SECOND_APP, "second-model", true, 1L));
        var first = candidate(FIRST_APP);
        clearInvocations(deployments);

        assertThatThrownBy(() -> resolver.resolve(scope(SECOND_APP), requirement, first.value()))
                .hasMessage("RELEASE_TARGET_MODEL_OWNER_INVALID");
        verifyNoInteractions(deployments);
        var second = candidate(SECOND_APP);
        var accepted = resolver.resolve(scope(SECOND_APP), requirement, second.value());
        assertThat(resolver.revalidate(scope(SECOND_APP), requirement, accepted).valid()).isTrue();
        assertThat(((BindingValue.CodeReference) accepted.value()).owner().appId()).isEqualTo(SECOND_APP);
    }

    @Test
    void modelOwnedOnlyByAnotherAppIsUnavailableWithoutADeploymentFallback() {
        available(managed(FIRST_APP, "private-model", true, 1L));
        var first = candidate(FIRST_APP);

        assertThat(resolver.candidates(scope(SECOND_APP), requirement, QUERY).items()).isEmpty();
        assertThatThrownBy(() -> resolver.currentRevision(scope(SECOND_APP).access(), CODE))
                .hasMessage("AI model profile is unavailable: analysis");
        assertThatThrownBy(() -> resolver.resolve(scope(SECOND_APP), requirement, first.value()))
                .hasMessage("RELEASE_TARGET_MODEL_OWNER_INVALID");
        verify(catalog, never()).find(null, CODE);
    }

    @Test
    void disabledAppModelInvalidatesTheBindingAndShadowsTheSameCodeDeploymentDefault() {
        deploymentDefault();
        available(managed(FIRST_APP, "managed-model", true, 1L));
        var first = candidate(FIRST_APP);
        var accepted = resolver.resolve(scope(FIRST_APP), requirement, first.value());

        available(managed(FIRST_APP, "managed-model", false, 2L));

        assertThat(resolver.candidates(scope(FIRST_APP), requirement, QUERY).items()).isEmpty();
        assertThat(resolver.revalidate(scope(FIRST_APP), requirement, accepted).valid()).isFalse();
        assertThatThrownBy(() -> resolver.currentRevision(scope(FIRST_APP).access(), CODE))
                .hasMessage("AI model profile is disabled: analysis");
        var second = candidate(SECOND_APP);
        assertThat(((BindingValue.CodeReference) second.value()).owner())
                .isEqualTo(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null));
        assertThat(resolver.resolve(scope(SECOND_APP), requirement, second.value()).targetConfigRevision())
                .isEqualTo(second.targetConfigRevision());
    }

    @Test
    void changingSettingsBackDoesNotReviveAnOldBinding() {
        available(managed(FIRST_APP, "original-model", true, 1L));
        var first = candidate(FIRST_APP);
        var accepted = resolver.resolve(scope(FIRST_APP), requirement, first.value());

        available(managed(FIRST_APP, "replacement-model", true, 2L));
        assertThat(resolver.revalidate(scope(FIRST_APP), requirement, accepted).valid()).isFalse();

        available(managed(FIRST_APP, "original-model", true, 3L));
        var changedBack = candidate(FIRST_APP);
        assertThat(changedBack.targetConfigRevision()).isNotEqualTo(first.targetConfigRevision());
        assertThat(resolver.revalidate(scope(FIRST_APP), requirement, accepted).valid()).isFalse();
        assertThatThrownBy(() -> resolver.resolve(scope(FIRST_APP), requirement, first.value()))
                .hasMessage("RELEASE_TARGET_MODEL_REVISION_MISMATCH");
    }

    @Test
    void gatewayFingerprintChangeInvalidatesManagedModelBindingWithoutChangingItsCatalogVersion() {
        var model = managed(FIRST_APP, "managed-model", true, 1L);
        available(model);
        var first = candidate(FIRST_APP);
        var accepted = resolver.resolve(scope(FIRST_APP), requirement, first.value());

        when(deployments.revision(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.eq(11L), org.mockito.ArgumentMatchers.eq(CODE))).thenReturn("e".repeat(64));

        assertThat(catalog.find(FIRST_APP, CODE)).contains(model);
        assertThat(candidate(FIRST_APP).targetConfigRevision()).isNotEqualTo(first.targetConfigRevision());
        assertThat(resolver.revalidate(scope(FIRST_APP), requirement, accepted).valid()).isFalse();
    }

    private void available(AiManagedModelProfile model) {
        when(catalog.find(model.appId(), model.code())).thenReturn(Optional.of(model));
        when(catalog.list(model.appId())).thenReturn(List.of(model));
    }

    private void deploymentDefault() {
        var profile = new AiProperties.ModelProfile();
        profile.setModel("deployment-model");
        profile.setMaxInputTokens(16000);
        profile.setMaxOutputTokens(2000);
        properties.setModelProfiles(Map.of(CODE, profile));
    }

    private BindingCandidate candidate(Long appId) {
        var candidates = resolver.candidates(scope(appId), requirement, QUERY);
        assertThat(candidates.items()).hasSize(1);
        return candidates.items().getFirst();
    }

    private static AiManagedModelProfile managed(Long appId, String modelName, boolean enabled, Long version) {
        var settings = new AiModelProfileSettings(modelName, 16000, 2000, Set.of(AiInputModality.TEXT), 4096, 8192);
        return new AiManagedModelProfile(100L + appId, appId, CODE, settings, enabled, version,
                41L, 42L, CREATED_AT, CREATED_AT.plusSeconds(version), MetadataScope.APP, null);
    }

    private static EnvironmentRequirement requirement() {
        var json = new PortableArtifactJson();
        String contract = json.canonicalJson(Map.of("schemaVersion", 1, "inputModalities", List.of("TEXT"),
                "requiredCapabilities", List.of("NATIVE_TOOL_CALLING"), "minimumInputTokens", 8000, "minimumOutputTokens", 1000));
        return new EnvironmentRequirement("model:analysis", "MODEL_PROFILE", contract, json.digest(contract));
    }

    private static BindingScope scope(Long appId) {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                new SecurityActor(PrincipalType.SYS_USER, 41L, "operator", "INTERNAL"), Set.of(),
                Set.of("ai:use-case:read"), List.of(), "model-binding-test");
        return BindingScopes.app(new ReleaseAccess(appId, context.appContext().appCode(), 11L,
                new ReleaseActor(PrincipalType.SYS_USER, 41L, null), context));
    }
}
