package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataSchema;
import io.saasforge.cache.application.CachePolicyInstallationService;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.PreparationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CachePolicyMetadataContributorTest {
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-05T00:00:00Z"), ZoneOffset.UTC);
    private final CachePolicyInstallationService service = mock(CachePolicyInstallationService.class);
    private final io.saasforge.cache.port.CachePolicyRepository policies = mock(io.saasforge.cache.port.CachePolicyRepository.class);
    private final CachePolicyMetadataSchema schema = new CachePolicyMetadataSchema(new MetadataSnapshotCodec());
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final CachePolicy policy = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(21), Duration.ofSeconds(75),
            Duration.ZERO, 1000, 500000, 5000, false);
    private CachePolicyMetadataContributor contributor() {
        return new CachePolicyMetadataContributor(service, schema, materials, json, new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(), clock, policies);
    }

    @Test void exactExportPreservesAllBudgetsAndCapabilityWithoutLocalIdentifiers() {
        var snapshot = schema.snapshot(policy);
        when(service.exportRevision(any(), any(), anyString(), any())).thenReturn(new MetadataRevision(9007199254740993L,
                new MetadataIdentity(MetadataScope.APP, 2L, "CACHE_POLICY", "metadata-content"), 7, null, MetadataOperation.UPDATE,
                snapshot, null, 42L, 2L, 9L, clock.instant(), "PUBLISHED", true, "9007199254740993", null));
        when(service.sceneContract("metadata-content")).thenReturn(Map.of("codecVersion", 1, "maximumEntries", 10000));
        var artifact = contributor().export(access(), new ExportRequest(key(), 9007199254740993L, "source"));
        assertThat(schema.policy(schema.encode(artifact.schemaVersion(), artifact.payloadJson()))).isEqualTo(policy);
        assertThat(artifact.ref().version()).isEqualTo("7");
        assertThat(artifact.capabilities()).singleElement().satisfies(value -> assertThat(value.kind()).isEqualTo("CACHE_SCENE"));
        assertThat(artifact.payloadJson()).doesNotContain("9007199254740993", "actorId", "appId");
    }

    @Test void portablePreparationHasCurrentValidationAndCreatesNoNativeCandidateOrPublication() {
        var snapshot = schema.snapshot(policy);
        when(service.exportRevision(any(), any(), anyString(), any())).thenReturn(new MetadataRevision(99L,
                new MetadataIdentity(MetadataScope.APP, 2L, "CACHE_POLICY", "metadata-content"), 7, null, MetadataOperation.UPDATE,
                snapshot, null, 42L, 2L, 9L, clock.instant(), "PUBLISHED", true, "99", null));
        when(service.sceneContract("metadata-content")).thenReturn(Map.of("codecVersion", 1, "maximumEntries", 10000));
        when(service.prepare(any(), any(), any(), anyString(), any())).thenAnswer(call -> new CachePolicyInstallationService.Prepared(
                call.getArgument(1), call.getArgument(2), call.getArgument(3), call.getArgument(4), 2L, 9L));
        var artifact = contributor().export(access(), new ExportRequest(key(), 99L, "source"));
        var material = InstallationMaterial.create(91L, 2L, 9L, 92L, 1, artifact,
                new NativeMetadataOwner(MetadataScope.APP, 2L, null), Map.of(), Map.of(), Map.of(), access().actor(), access().actor(), clock.instant());
        var prepared = contributor().prepare(new InstallScope(access(), 92L, 1), new InstallInput(material, Optional.empty()));
        assertThat(prepared.mode()).isEqualTo(MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL);
        assertThat(prepared.candidate()).isNull();
        assertThat(prepared.state(clock.instant())).isEqualTo(PreparationState.READY);
        verify(service, never()).publish(any(), any(), any());
    }

    @Test void changedNativeCapabilityProducesAnInvalidPreflightReport() {
        when(service.sceneContract("metadata-content")).thenReturn(Map.of("codecVersion", 1, "maximumEntries", 10000));
        var capabilities = List.of(new io.saasforge.metadatarelease.core.model.CapabilityRequirement("CACHE_SCENE", "metadata-content", "1", "a".repeat(64)));
        String payload = schema.snapshot(policy).canonicalJson();
        String digest = json.artifactDigest(key(), "source", "7", 1, payload, List.of(), List.of(), capabilities, List.of());
        var artifact = new io.saasforge.metadatarelease.core.model.PortableArtifact(
                new io.saasforge.metadatarelease.core.model.ArtifactRef(key(), "source", "7", digest), 1, payload, List.of(), List.of(), capabilities, List.of());
        assertThat(contributor().validate(new InstallScope(access(), 92L, 1),
                new io.saasforge.metadatarelease.core.model.MetadataValidationInput(artifact, Map.of(), Map.of())).valid()).isFalse();
    }

    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(longs = {2, 83})
    void restoringAnAppOverrideShowsActualGlobalOrRegisteredDefaultInheritance(long app) {
        var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var inherited = new CachePolicy(CacheMode.TIERED, Duration.ofSeconds(31), Duration.ofSeconds(91), Duration.ofSeconds(3), 1000, 500000, 5000, false);
        when(policies.findGlobal("metadata-content")).thenReturn(Optional.of(new io.saasforge.cache.core.CachePolicyRecord(
                81L, io.saasforge.cache.core.CachePolicyScope.global(), "metadata-content", inherited, 3, 42L, clock.instant(), 42L, clock.instant())));
        var appRevert = restorePlan(owner, policy, null);
        var impact = contributor().restoreRuntimeImpact(access(app), appRevert, Map.of(appRevert.source(), appRevert));
        assertCacheEffect(impact, "TIERED", "31000");
        when(policies.findGlobal("metadata-content")).thenReturn(Optional.empty());
        when(service.sceneContract("metadata-content")).thenReturn(Map.of("defaultPolicy", io.saasforge.cache.core.CachePolicy.off()));
        assertCacheEffect(contributor().restoreRuntimeImpact(access(app), appRevert, Map.of(appRevert.source(), appRevert)), "OFF", "10000");
    }

    @Test void packageRestorationUsesRestoredGlobalPolicyRatherThanTheGlobalPolicyBeingWithdrawn() {
        var globalCurrent = new CachePolicy(CacheMode.TIERED, Duration.ofSeconds(31), Duration.ofSeconds(91), Duration.ZERO, 1000, 500000, 5000, false);
        var globalBefore = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(11), Duration.ofSeconds(75), Duration.ZERO, 1000, 500000, 5000, false);
        var app = restorePlan(new NativeMetadataOwner(MetadataScope.APP, 2L, null), policy, null);
        var global = restorePlan(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), globalCurrent, globalBefore);
        assertCacheEffect(contributor().restoreRuntimeImpact(access(), app, Map.of(app.source(), app, global.source(), global)), "LOCAL", "11000");
        verify(policies, never()).findGlobal(anyString());
    }

    private static void assertCacheEffect(io.saasforge.metadatarelease.core.application.RuntimeImpact impact, String mode, String localMillis) {
        assertThat(impact.status()).isEqualTo(io.saasforge.metadatarelease.core.application.RuntimeImpact.Status.KNOWN);
        assertThat(impact.effects()).filteredOn(value -> value.field() == io.saasforge.metadatarelease.core.application.RuntimeImpact.Field.CACHE_MODE)
                .singleElement().satisfies(value -> assertThat(value.proposed()).isEqualTo(new io.saasforge.metadatarelease.core.application.RuntimeImpact.TextValue(mode)));
        assertThat(impact.effects()).filteredOn(value -> value.field() == io.saasforge.metadatarelease.core.application.RuntimeImpact.Field.CACHE_LOCAL_TTL_MILLIS)
                .singleElement().satisfies(value -> assertThat(value.proposed()).isEqualTo(new io.saasforge.metadatarelease.core.application.RuntimeImpact.MillisecondsValue(localMillis)));
    }
    private io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan restorePlan(NativeMetadataOwner owner, CachePolicy current, CachePolicy previous) {
        var key = new ArtifactKey("CACHE_POLICY", owner.scope().name(), owner.appId() == null ? null : "app-" + owner.appId(), null, "metadata-content");
        var source = new io.saasforge.metadatarelease.core.model.ArtifactRef(key, "cache", "1", "a".repeat(64));
        var reference = new io.saasforge.metadatarelease.core.model.PreparedArtifact.Reference(91L, 92L, 1, source, owner,
                "b".repeat(64), MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, null);
        var resource = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey("CACHE_POLICY", owner, "metadata-content");
        var before = previous == null ? new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AbsentHead(resource) : cacheHead(resource, previous);
        var after = cacheHead(resource, current);
        var plan = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan(reference, List.of(), before,
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.PUBLISH, "a".repeat(64), "b".repeat(64), null, List.of(), null, List.of());
        var nativeVersion = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion(source, resource, 100L, 101L,
                new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(1), "a".repeat(64), "b".repeat(64), null);
        var applied = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem(plan, nativeVersion, before, after);
        return new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan(applied, after, before, List.of(), previous == null, "c".repeat(64), List.of());
    }
    private io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead cacheHead(
            io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey key, CachePolicy policy) {
        var scope = new io.saasforge.cache.core.CachePolicyScope(key.owner().scope(), key.owner().appId());
        var runtime = new CachePolicyInstallationService.RuntimeProvenance(201L, scope, key.resourceCode(), policy, 42L, clock.instant());
        var state = new CachePolicyInstallationService.Projection(100L, null, 101L, runtime);
        String encoded = json.canonicalJson(state);
        return new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead(key, 100L,
                new io.saasforge.metadata.installation.NativeMetadataRevision.StateDigest(json.digest(encoded)), encoded, json.digest(encoded));
    }

    private ArtifactKey key() { return new ArtifactKey("CACHE_POLICY", "APP", "app-a", null, "metadata-content"); }
    private ReleaseAccess access() { return access(2L); }
    private ReleaseAccess access(long app) {
        String appCode = app == 2L ? "app-a" : "app-" + app;
        var context = new SecurityContext(new TenantContext(9L, "operator", "PLATFORM", "Operator", 1),
                new AppContext(app, appCode, "App", 1), new SecurityActor(PrincipalType.SYS_USER, 42L, "User", "INTERNAL"),
                Set.of(), Set.of("cache:policy:read", "cache:policy:write", "cache:policy:restore"), List.of(), "test");
        return new ReleaseAccess(app, appCode, 9L, new ReleaseActor(PrincipalType.SYS_USER, 42L, null), context);
    }
}
