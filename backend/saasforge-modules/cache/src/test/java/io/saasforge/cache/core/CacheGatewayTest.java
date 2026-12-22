package io.saasforge.cache.core;

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.port.CacheReadGuard;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CacheGatewayTest {
    static final CacheSceneDefinition<String, String> SCENE = new CacheSceneDefinition<>("test-content", Set.of(CacheMode.values()), 1,
            k -> k, new ValueCodec<>() {
                public byte[] encode(String value) { return value.getBytes(StandardCharsets.UTF_8); }
                public String decode(byte[] value) { return new String(value, StandardCharsets.UTF_8); }
            }, false, Duration.ofMinutes(5), 1000, 1048576, 1024, CachePolicy.off(), false);
    private final MutableClock clock = new MutableClock();
    private final AtomicInteger loads = new AtomicInteger();
    private CachePolicy policy(CacheMode mode) { return new CachePolicy(mode, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO, 100, 1048576, 1024, true); }
    private DefaultCacheGateway gateway(CacheMode mode, CacheReadGuard guard, CacheLoadCoordinator coordinator) {
        return new DefaultCacheGateway("test", (code, scope) -> new ResolvedCachePolicy(policy(mode), "g1"),
                new CaffeineCacheLayer(clock, 67108864), null, coordinator, guard, clock);
    }
    private CacheLoadResult<String> source() { return CacheLoadResult.found("value-" + loads.incrementAndGet()); }
    @Test void offCallsSourceEveryTimeAndLocalExpires() {
        try (var coordinator = new CacheLoadCoordinator(32, Duration.ofSeconds(5))) {
            var off = gateway(CacheMode.OFF, () -> true, coordinator);
            assertThat(off.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source).value()).isEqualTo("value-1");
            assertThat(off.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source).value()).isEqualTo("value-2");
            var local = gateway(CacheMode.LOCAL, () -> true, coordinator);
            local.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source);
            assertThat(local.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source).origin()).isEqualTo(CacheRead.Origin.L1);
            clock.now = clock.now.plusSeconds(11);
            assertThat(local.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source).value()).isEqualTo("value-4");
        }
    }
    @Test void differentAppAndTenantNeverShareAndTransactionBypasses() {
        try (var coordinator = new CacheLoadCoordinator(32, Duration.ofSeconds(5))) {
            var gateway = gateway(CacheMode.LOCAL, () -> true, coordinator);
            for (var scope : java.util.List.of(CacheDataScope.global(), CacheDataScope.app(2L), CacheDataScope.app(3L), CacheDataScope.tenant(2L, 8L), CacheDataScope.tenant(2L, 9L))) gateway.getOrLoad(SCENE, scope, "one", this::source);
            assertThat(loads.get()).isEqualTo(5);
            var bypass = gateway(CacheMode.LOCAL, () -> false, coordinator);
            bypass.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source);
            bypass.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source);
            assertThat(loads.get()).isEqualTo(7);
        }
    }
    @Test void failuresAbsenceAndOversizedContentAreNotCached() {
        try (var coordinator = new CacheLoadCoordinator(32, Duration.ofSeconds(5))) {
            var gateway = gateway(CacheMode.LOCAL, () -> true, coordinator);
            assertThatThrownBy(() -> gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "one", () -> { throw new IllegalStateException("source failed"); })).hasMessage("source failed");
            gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "one", CacheLoadResult::absent);
            assertThat(gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source).value()).isEqualTo("value-1");
            for (int i = 0; i < 2; i++) assertThat(gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "large", () -> { loads.incrementAndGet(); return CacheLoadResult.found("x".repeat(2048)); }).origin()).isEqualTo(CacheRead.Origin.SOURCE);
            assertThat(loads.get()).isEqualTo(3);
        }
    }
    @Test void sameKeyConcurrentMissLoadsOnceAndInvalidationRejectsOldWrite() throws Exception {
        try (var coordinator = new CacheLoadCoordinator(32, Duration.ofSeconds(5)); var pool = Executors.newFixedThreadPool(2)) {
            var gateway = gateway(CacheMode.LOCAL, () -> true, coordinator);
            CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
            java.util.function.Supplier<CacheLoadResult<String>> loader = () -> { loads.incrementAndGet(); entered.countDown(); try { release.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new RuntimeException(e); } return CacheLoadResult.found("old"); };
            var first = pool.submit(() -> gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "one", loader));
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            gateway.invalidate(SCENE, CacheDataScope.app(2L), "one");
            release.countDown(); first.get(3, TimeUnit.SECONDS);
            assertThat(gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source).value()).isEqualTo("value-2");
        }
    }
    @Test void corruptedLocalContentReloadsInsteadOfFailingBusinessRead() {
        try (var coordinator = new CacheLoadCoordinator(2, Duration.ofSeconds(1))) {
            var scene = new CacheSceneDefinition<String, String>("json", Set.of(CacheMode.values()), 1, key -> key,
                    new io.saasforge.cache.adapter.serialization.JsonValueCodec<>(String.class), false, Duration.ofMinutes(5), 1000, 1048576, 1024, CachePolicy.off(), false);
            var local = new CaffeineCacheLayer(clock, 1048576);
            var address = CacheAddress.of("test", scene, CacheDataScope.app(2L), "key", "g1");
            var token = local.read(address, policy(CacheMode.LOCAL), Duration.ofMinutes(5)).generation();
            local.putIfCurrent(address, token, new CacheEntry(true, "corrupt".getBytes(StandardCharsets.UTF_8), clock.instant(), clock.instant().plusSeconds(10), 1),
                    policy(CacheMode.LOCAL), Duration.ofMinutes(5), Duration.ofSeconds(10));
            var gateway = new DefaultCacheGateway("test", (code, scope) -> new ResolvedCachePolicy(policy(CacheMode.LOCAL), "g1"), local, null, coordinator, () -> true, clock);
            assertThat(gateway.getOrLoad(scene, CacheDataScope.app(2L), "key", this::source).value()).isEqualTo("value-1");
        }
    }
    @Test void negativeEntryExpiresAndCapacityEvictionNeverAcceptsEvictedToken() {
        var scene = new CacheSceneDefinition<String, String>("optional", SCENE.allowedModes(), 1, SCENE.keyEncoder(), SCENE.valueCodec(), true,
                SCENE.maximumTtl(), SCENE.maximumEntries(), SCENE.maximumWeightBytes(), SCENE.maximumEntryBytes(), CachePolicy.off(), false);
        var policy = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(2), 1, 1048576, 1024, true);
        try (var coordinator = new CacheLoadCoordinator(2, Duration.ofSeconds(1))) {
            var local = new CaffeineCacheLayer(clock, 1048576);
            var gateway = new DefaultCacheGateway("test", (code, scope) -> new ResolvedCachePolicy(policy, "g1"), local, null, coordinator, () -> true, clock);
            gateway.getOrLoad(scene, CacheDataScope.app(2L), "one", CacheLoadResult::absent);
            assertThat(gateway.getOrLoad(scene, CacheDataScope.app(2L), "one", this::source).found()).isFalse();
            clock.now = clock.now.plusSeconds(3);
            assertThat(gateway.getOrLoad(scene, CacheDataScope.app(2L), "one", this::source).value()).isEqualTo("value-1");
            gateway.getOrLoad(scene, CacheDataScope.app(2L), "two", this::source);
            assertThat(gateway.getOrLoad(scene, CacheDataScope.app(2L), "one", this::source).origin()).isEqualTo(CacheRead.Origin.SOURCE);
            var address = CacheAddress.of("test", scene, CacheDataScope.app(2L), "old", "g1");
            var token = local.read(address, policy, Duration.ofSeconds(30)).generation();
            local.clear();
            assertThat(local.putIfCurrent(address, token, new CacheEntry(true, new byte[]{42}, clock.instant(), clock.instant().plusSeconds(10), 1), policy, Duration.ofSeconds(30), Duration.ofSeconds(10))).isFalse();
        }
    }
    @Test void switchingGenerationNeverReadsEarlierValueAndRedisFailureDoesNotPopulateLocal() {
        try (var coordinator = new CacheLoadCoordinator(2, Duration.ofSeconds(1))) {
            var resolved = new java.util.concurrent.atomic.AtomicReference<>(new ResolvedCachePolicy(policy(CacheMode.LOCAL), "g1"));
            var local = new CaffeineCacheLayer(clock, 1048576);
            var redis = org.mockito.Mockito.mock(io.saasforge.cache.port.CacheLayer.class);
            org.mockito.Mockito.when(redis.read(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenThrow(new IllegalStateException("disconnected"));
            var gateway = new DefaultCacheGateway("test", (code, scope) -> resolved.get(), local, redis, coordinator, () -> true, clock);
            gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source);
            resolved.set(new ResolvedCachePolicy(policy(CacheMode.LOCAL), "g2"));
            assertThat(gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source).value()).isEqualTo("value-2");
            resolved.set(new ResolvedCachePolicy(policy(CacheMode.TIERED), "g3"));
            gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source);
            assertThat(gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "one", this::source).value()).isEqualTo("value-4");
            assertThatThrownBy(() -> gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "failure", () -> { throw new IllegalStateException("database failed"); })).hasMessage("database failed");
        }
    }
    @Test void policySwitchDuringLoadCannotBackfillNewGeneration() throws Exception {
        try (var coordinator = new CacheLoadCoordinator(4, Duration.ofSeconds(3)); var executor = Executors.newSingleThreadExecutor()) {
            var current = new java.util.concurrent.atomic.AtomicReference<>(new ResolvedCachePolicy(policy(CacheMode.LOCAL), "before"));
            var local = new CaffeineCacheLayer(clock, 1048576);
            var gateway = new DefaultCacheGateway("test", (scene, scope) -> current.get(), local, null, coordinator, () -> true, clock);
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var old = executor.submit(() -> gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "key", () -> {
                entered.countDown();
                try { if (!release.await(2, TimeUnit.SECONDS)) throw new IllegalStateException("fixture release timeout"); }
                catch (InterruptedException failure) { throw new IllegalStateException(failure); }
                return CacheLoadResult.found("old");
            }));
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            current.set(new ResolvedCachePolicy(policy(CacheMode.LOCAL), "after"));
            assertThat(gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "key", () -> CacheLoadResult.found("new")).value()).isEqualTo("new");
            release.countDown();
            assertThat(old.get(2, TimeUnit.SECONDS).value()).isEqualTo("old");
            assertThat(gateway.getOrLoad(SCENE, CacheDataScope.app(2L), "key", this::source).value()).isEqualTo("new");
            assertThat(gateway.getOrLoad(SCENE, CacheDataScope.app(3L), "key", this::source).value()).isEqualTo("value-1");
        }
    }
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-09-26T00:00:00Z");
        public ZoneId getZone() { return ZoneId.of("UTC"); }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }
}
