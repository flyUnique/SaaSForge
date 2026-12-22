package io.saasforge.cache.core;

import io.saasforge.cache.adapter.metadata.MetadataContentCache;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MetadataDefaultCachePolicyTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-04T00:00:00Z"), ZoneOffset.UTC);
    private final AtomicCachePolicySnapshotStore store = new AtomicCachePolicySnapshotStore();
    private final CacheSceneDefinition<?, ?> scene = MetadataContentCache.scene("metadata-content");

    private DefaultCachePolicyResolver resolver() {
        return new DefaultCachePolicyResolver(store, clock, Duration.ofSeconds(60), new CacheSceneRegistry(List.of(scene)));
    }

    @Test void verifiedEmptyConfigurationUsesTheBoundedLocalDefaultForBothAppsAndGlobal() {
        store.install(new CachePolicySnapshot(Map.of(), Map.of(), clock.instant(), true));
        for (var scope : List.of(CacheDataScope.app(1L), CacheDataScope.app(2L), CacheDataScope.tenant(1L, 9L), CacheDataScope.global())) {
            var resolved = resolver().resolve(scene.code(), scope);
            assertThat(resolved.policy().mode()).isEqualTo(CacheMode.LOCAL);
            assertThat(resolved.policy().localTtl()).isEqualTo(Duration.ofSeconds(60));
            assertThat(resolved.policy().redisTtl()).isEqualTo(Duration.ofSeconds(300));
            assertThat(resolved.policy().negativeTtl()).isZero();
            assertThat(resolved.policy().maximumEntries()).isEqualTo(10000);
            assertThat(resolved.policy().maximumWeightBytes()).isEqualTo(16777216);
            assertThat(resolved.policy().maximumEntryBytes()).isEqualTo(524288);
            resolved.policy().validate(scene, false);
        }
        assertThat(resolver().resolve("unregistered", CacheDataScope.app(1L)).policy().mode()).isEqualTo(CacheMode.OFF);
    }

    @Test void publishedAppAndGlobalPoliciesOverrideDefaultsAndRemovingOverridesChangesGeneration() {
        var global = CachePolicyScope.global();
        var app = CachePolicyScope.app(1L);
        var globalOff = row(10L, global, CachePolicy.off());
        var appLocal = row(11L, app, new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(60), Duration.ofSeconds(300), Duration.ZERO, 10000, 16777216, 524288, true));
        store.install(new CachePolicySnapshot(Map.of(global, 1L, app, 1L), Map.of(new CachePolicyKey(global, scene.code()), globalOff,
                new CachePolicyKey(app, scene.code()), appLocal), clock.instant(), true));
        assertThat(resolver().resolve(scene.code(), CacheDataScope.app(1L)).policy().mode()).isEqualTo(CacheMode.LOCAL);
        assertThat(resolver().resolve(scene.code(), CacheDataScope.app(2L)).policy().mode()).isEqualTo(CacheMode.OFF);
        var original = resolver().resolve(scene.code(), CacheDataScope.app(1L)).generation();
        store.install(new CachePolicySnapshot(Map.of(global, 1L, app, 2L), Map.of(new CachePolicyKey(global, scene.code()), globalOff), clock.instant(), true));
        assertThat(resolver().resolve(scene.code(), CacheDataScope.app(1L)).policy().mode()).isEqualTo(CacheMode.OFF);
        assertThat(resolver().resolve(scene.code(), CacheDataScope.app(1L)).generation()).isNotEqualTo(original);
        store.install(new CachePolicySnapshot(Map.of(global, 2L, app, 2L), Map.of(), clock.instant(), true));
        assertThat(resolver().resolve(scene.code(), CacheDataScope.app(1L)).policy().mode()).isEqualTo(CacheMode.LOCAL);
    }

    @Test void defaultsNeverOverrideUninitializedStaleOrUnsafeBootstrap() {
        assertThat(resolver().resolve(scene.code(), CacheDataScope.app(1L)).policy().mode()).isEqualTo(CacheMode.OFF);
        store.install(new CachePolicySnapshot(Map.of(), Map.of(), clock.instant().minusSeconds(60), true));
        assertThat(resolver().resolve(scene.code(), CacheDataScope.app(1L)).policy().mode()).isEqualTo(CacheMode.OFF);
        store.install(new CachePolicySnapshot(Map.of(), Map.of(), clock.instant(), true));
        store.fail("REVISION_ROLLBACK", true);
        assertThat(resolver().resolve(scene.code(), CacheDataScope.app(1L)).policy().mode()).isEqualTo(CacheMode.OFF);
    }

    private CachePolicyRecord row(Long id, CachePolicyScope scope, CachePolicy policy) {
        return new CachePolicyRecord(id, scope, scene.code(), policy, 1L, 42L, clock.instant(), 42L, clock.instant());
    }
}
