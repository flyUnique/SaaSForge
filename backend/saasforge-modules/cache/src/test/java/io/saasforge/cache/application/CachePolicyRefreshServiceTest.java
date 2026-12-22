package io.saasforge.cache.application;

import io.saasforge.cache.core.AtomicCachePolicySnapshotStore;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyRecord;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.cache.core.CacheSceneDefinition;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.core.DefaultCachePolicyResolver;
import io.saasforge.cache.core.ValueCodec;
import io.saasforge.cache.port.CachePolicyRepository;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CachePolicyRefreshServiceTest {
    final CachePolicyRepository repository = mock(CachePolicyRepository.class);
    final MutableClock clock = new MutableClock();
    final AtomicCachePolicySnapshotStore store = new AtomicCachePolicySnapshotStore();

    final CachePolicy global = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO, 100, 1048576, 1024, true);
    final CacheSceneDefinition<String, String> scene = new CacheSceneDefinition<>("content", Set.of(CacheMode.values()), 1, k -> k, new ValueCodec<>() {
        public byte[] encode(String value) { return value.getBytes(java.nio.charset.StandardCharsets.UTF_8); }
        public String decode(byte[] bytes) { return new String(bytes, java.nio.charset.StandardCharsets.UTF_8); }
    }, false, Duration.ofMinutes(5), 1000, 1048576, 1024, CachePolicy.off(), false);
    final DefaultCachePolicyResolver resolver = new DefaultCachePolicyResolver(store, clock, Duration.ofSeconds(60), new CacheSceneRegistry(List.of(scene)));
    CachePolicyRefreshService refresh() { return new CachePolicyRefreshService(new CachePolicySnapshotLoader(repository, new CacheSceneRegistry(List.of(scene)), clock, false, 4096, 16384), store); }
    void db(long globalRevision, long appRevision, boolean override) {
        when(repository.scanPlatformRevisions(anyInt())).thenReturn(Map.of(CachePolicyScope.global(), globalRevision, CachePolicyScope.app(2L), appRevision));
        var rows = new java.util.ArrayList<CachePolicyRecord>(); rows.add(row(CachePolicyScope.global(), global));
        if (override) rows.add(row(CachePolicyScope.app(2L), new CachePolicy(CacheMode.OFF, global.localTtl(), global.redisTtl(), global.negativeTtl(), 100, 1048576, 1024, true)));
        when(repository.scanPlatformPolicies(anyInt())).thenReturn(rows);
    }
    @Test void unchangedRevisionRefreshesFreshnessWithoutContentOrBusinessPolicyIo() {
        db(1, 0, false); var service = refresh(); assertThat(service.refresh().successful()).isTrue();
        for (int i=0; i<3; i++) { clock.now = clock.now.plusSeconds(40); assertThat(service.refresh().successful()).isTrue(); }
        for (int i=0; i<100; i++) assertThat(resolver.resolve("content", CacheDataScope.app(3L)).policy().mode()).isEqualTo(CacheMode.LOCAL);
        verify(repository, times(1)).scanPlatformPolicies(anyInt()); verify(repository, times(4)).scanPlatformRevisions(anyInt());
    }
    @Test void staleAfter60SecondsBecomesOffAndFailedLoadDoesNotAdvanceAppliedVersion() {
        db(1, 0, false); var service = refresh(); service.refresh();
        when(repository.scanPlatformRevisions(anyInt())).thenThrow(new IllegalStateException("database unavailable"));
        clock.now = clock.now.plusSeconds(59); assertThat(service.refresh().successful()).isFalse();
        assertThat(resolver.resolve("content", CacheDataScope.app(2L)).policy().mode()).isEqualTo(CacheMode.LOCAL);
        clock.now = clock.now.plusSeconds(2); assertThat(resolver.resolve("content", CacheDataScope.app(2L)).policy().mode()).isEqualTo(CacheMode.OFF);
        assertThat(store.snapshot().revisions().get(CachePolicyScope.global())).isEqualTo(1);
    }
    @Test void overrideDeleteOffOnAndGlobalChangesNeverReuseNamespace() {
        db(1, 0, false); var service = refresh(); service.refresh();
        String first = resolver.resolve("content", CacheDataScope.app(2L)).generation();
        db(1, 1, true); service.refresh(); assertThat(resolver.resolve("content", CacheDataScope.app(2L)).policy().mode()).isEqualTo(CacheMode.OFF);
        db(1, 2, false); service.refresh(); assertThat(resolver.resolve("content", CacheDataScope.app(2L)).generation()).isNotEqualTo(first);
        assertThat(resolver.resolve("content", CacheDataScope.app(3L)).policy().mode()).isEqualTo(CacheMode.LOCAL);
        db(2, 2, false); service.refresh(); assertThat(resolver.resolve("content", CacheDataScope.app(2L)).generation()).isNotEqualTo(first);
    }
    @Test void databaseRevisionRollbackImmediatelyBypassesAndDoesNotLowerWatermark() {
        db(3, 0, false); var service = refresh(); service.refresh(); db(2, 0, false);
        assertThat(service.refresh().successful()).isFalse();
        assertThat(resolver.resolve("content", CacheDataScope.app(3L)).policy().mode()).isEqualTo(CacheMode.OFF);
        assertThat(store.snapshot().revisions().get(CachePolicyScope.global())).isEqualTo(3);
    }
    @Test void twoIndependentNodesRecoverLostHintsByPolling() {
        db(1, 0, false); var service = refresh(); service.refresh();
        var another = new AtomicCachePolicySnapshotStore();
        var second = new CachePolicyRefreshService(new CachePolicySnapshotLoader(repository, new CacheSceneRegistry(List.of(scene)), clock, false, 4096, 16384), another);
        second.refresh(); db(2, 1, true); service.refresh();
        assertThat(another.snapshot().revisions().get(CachePolicyScope.global())).isEqualTo(1);
        second.refresh(); assertThat(another.snapshot().revisions()).isEqualTo(store.snapshot().revisions());
    }
    CachePolicyRecord row(CachePolicyScope scope, CachePolicy policy) { return new CachePolicyRecord(scope.appId() == null ? 100L : 101L, scope, "content", policy, 1, 42L, clock.instant(), 42L, clock.instant()); }
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-09-26T00:00:00Z");
        public ZoneId getZone() { return ZoneId.of("UTC"); }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }
}
