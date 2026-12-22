package io.saasforge.cache.adapter.metadata;

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CacheRead;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataContentCacheTest {
    private final CacheLoadCoordinator loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2));
    private final MetadataSnapshotCodec codec = new MetadataSnapshotCodec();
    private final AtomicInteger sourceCalls = new AtomicInteger();
    private final Clock clock = Clock.systemUTC();
    private final MetadataContentCache cache = new MetadataContentCache(new DefaultCacheGateway("test",
            (scene, scope) -> new ResolvedCachePolicy(new CachePolicy(CacheMode.LOCAL,
                    Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO,
                    100, 1048576, 262144, true), "generation-one"),
            new CaffeineCacheLayer(clock, 1048576), null, loads, new SpringCacheReadGuard(), clock));

    @AfterEach void cleanup() {
        TransactionSynchronizationManager.clear();
        loads.close();
    }

    @Test void exactVersionsAndAppsAndBindingsHaveSeparateEntries() {
        var scene = MetadataContentCache.scene("metadata-test-content");
        var one = snapshot("one");
        var two = snapshot("two");
        var first = reference(1L, 10L, "1", one, "a".repeat(64));
        assertThat(cache.load(scene, first, () -> source(one)).origin()).isEqualTo(CacheRead.Origin.SOURCE);
        assertThat(cache.load(scene, first, () -> source(two)).value()).isEqualTo(one);
        assertThat(cache.load(scene, reference(1L, 11L, "1", two, "a".repeat(64)), () -> source(two)).value()).isEqualTo(two);
        assertThat(cache.load(scene, reference(2L, 10L, "1", one, "a".repeat(64)), () -> source(one)).origin()).isEqualTo(CacheRead.Origin.SOURCE);
        assertThat(cache.load(scene, reference(1L, 10L, "1", one, "b".repeat(64)), () -> source(one)).origin()).isEqualTo(CacheRead.Origin.SOURCE);
        assertThat(sourceCalls).hasValue(4);
    }

    @Test void privateContentsUseBothAppAndTenantInAddressAndDataScope() {
        var scene = MetadataContentCache.scene("metadata-private-content");
        var content = snapshot("same");
        for (long[] pair : new long[][] {{2L, 9L}, {2L, 10L}, {3L, 9L}}) {
            var key = new MetadataContentReference(new MetadataIdentity(MetadataScope.TENANT, pair[0], pair[1], "TEST", "same"),
                    10L, "1", 1, content.digest(), null);
            assertThat(key.identity().tenantId()).isEqualTo(pair[1]);
            assertThat(cache.load(scene, key, () -> source(content)).origin()).isEqualTo(CacheRead.Origin.SOURCE);
        }
        assertThat(cache.load(scene, reference(2L, 10L, "1", content, null), () -> source(content)).origin())
                .isEqualTo(CacheRead.Origin.SOURCE);
        assertThat(sourceCalls).hasValue(4);
    }

    @Test void mutableNativeDraftRevisionCannotReadPreviousContent() {
        var scene = MetadataContentCache.scene("metadata-draft-content");
        var old = snapshot("old");
        var updated = snapshot("updated");
        cache.load(scene, reference(1L, 10L, "12", old, null), () -> source(old));
        assertThat(cache.load(scene, reference(1L, 10L, "13", updated, null), () -> source(updated)).value()).isEqualTo(updated);
        assertThat(sourceCalls).hasValue(2);
    }

    @Test void readRaceIsRejectedAndNeverPoisonsTheSelectedVersion() {
        var scene = MetadataContentCache.scene("metadata-race-content");
        var selected = snapshot("selected");
        var key = reference(1L, 10L, "1", selected, null);
        assertThatThrownBy(() -> cache.load(scene, key, () -> snapshot("changed")))
                .hasMessageContaining("METADATA_CONTENT_REVISION_MISMATCH");
        assertThat(cache.load(scene, key, () -> source(selected)).value()).isEqualTo(selected);
        assertThat(sourceCalls).hasValue(1);
    }

    @Test void sourceFailureAndMissingContentRemainVisibleAndTransactionsBypass() {
        var scene = MetadataContentCache.scene("metadata-source-content");
        var content = snapshot("original");
        var key = reference(1L, 10L, "1", content, null);
        assertThatThrownBy(() -> cache.load(scene, key, () -> { throw new IllegalStateException("source unavailable"); }))
                .hasMessage("source unavailable");
        assertThat(cache.load(scene, key, () -> null).found()).isFalse();
        cache.load(scene, key, () -> source(content));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThat(cache.load(scene, key, () -> source(content)).origin()).isEqualTo(CacheRead.Origin.SOURCE);
        assertThat(cache.load(scene, key, () -> source(content)).origin()).isEqualTo(CacheRead.Origin.SOURCE);
        assertThat(sourceCalls).hasValue(3);
    }

    @Test void readOnlyExactContentUsesCacheWithoutMovingItsLoaderOutOfTheTransactionThread() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        var originalThread = Thread.currentThread();
        var scene = MetadataContentCache.scene("metadata-readonly-content");
        var content = snapshot("read-only");
        var key = reference(1L, 10L, "1", content, null);
        var first = cache.load(scene, key, () -> {
            assertThat(Thread.currentThread()).isSameAs(originalThread);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return source(content);
        });
        assertThat(first.origin()).isEqualTo(CacheRead.Origin.SOURCE);
        assertThat(cache.load(scene, key, () -> source(content)).origin()).isEqualTo(CacheRead.Origin.L1);
        assertThat(sourceCalls).hasValue(1);
    }

    @Test void globalAndAppContentsCannotCollideAndInvalidReferencesReject() {
        var content = snapshot("shared");
        var scene = MetadataContentCache.scene("metadata-scope-content");
        var global = new MetadataContentReference(new MetadataIdentity(MetadataScope.GLOBAL, null, "TEST", "same"),
                10L, "1", 1, content.digest(), null);
        cache.load(scene, global, () -> source(content));
        assertThat(cache.load(scene, reference(1L, 10L, "1", content, null), () -> source(content)).origin()).isEqualTo(CacheRead.Origin.SOURCE);
        assertThatThrownBy(() -> reference(1L, 10L, "", content, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reference(1L, 10L, "1", content, "not-a-digest")).isInstanceOf(IllegalArgumentException.class);
    }

    private MetadataSnapshot snapshot(String text) {
        return codec.encode(1, "{\"text\":\"" + text + "\"}", Set.of("text"));
    }

    private MetadataSnapshot source(MetadataSnapshot snapshot) {
        sourceCalls.incrementAndGet();
        return snapshot;
    }

    private MetadataContentReference reference(Long appId, Long versionId, String revision,
            MetadataSnapshot snapshot, String bindings) {
        return new MetadataContentReference(new MetadataIdentity(MetadataScope.APP, appId, "TEST", "same"),
                versionId, revision, snapshot.schemaVersion(), snapshot.digest(), bindings);
    }
}
