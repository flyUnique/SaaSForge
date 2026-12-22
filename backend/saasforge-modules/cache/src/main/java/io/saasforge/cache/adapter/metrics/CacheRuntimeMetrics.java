package io.saasforge.cache.adapter.metrics;

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.core.AtomicCachePolicySnapshotStore;
import io.saasforge.cache.core.CacheInvalidationRetry;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;

public final class CacheRuntimeMetrics {
    private CacheRuntimeMetrics() { }
    public static void bind(MeterRegistry registry, CaffeineCacheLayer local, CacheLoadCoordinator loads,
            CacheInvalidationRetry retries, AtomicCachePolicySnapshotStore store, Clock clock) {
        Gauge.builder("saasforge.cache.local.slots", local, CaffeineCacheLayer::estimatedSlots).register(registry);
        Gauge.builder("saasforge.cache.local.weight", local, CaffeineCacheLayer::estimatedWeight).register(registry);
        FunctionCounter.builder("saasforge.cache.local.evictions", local, CaffeineCacheLayer::evictionCount).register(registry);
        Gauge.builder("saasforge.cache.loads.active", loads, CacheLoadCoordinator::activeLoads).register(registry);
        FunctionCounter.builder("saasforge.cache.loads.coalesced", loads, CacheLoadCoordinator::coalescedCount).register(registry);
        FunctionCounter.builder("saasforge.cache.loads.rejected", loads, CacheLoadCoordinator::rejectedCount).register(registry);
        FunctionCounter.builder("saasforge.cache.loads.timeouts", loads, CacheLoadCoordinator::timedOutCount).register(registry);
        Gauge.builder("saasforge.cache.invalidation.pending", retries, CacheInvalidationRetry::pending).register(registry);
        FunctionCounter.builder("saasforge.cache.invalidation.exhausted", retries, CacheInvalidationRetry::exhausted).register(registry);
        Gauge.builder("saasforge.cache.policy.unsafe", store, value -> value.unsafe() ? 1 : 0).register(registry);
        Gauge.builder("saasforge.cache.policy.verified.age", store, value -> value.snapshot().initialized()
                ? Math.max(0, Duration.between(value.snapshot().verifiedAt(), clock.instant()).toSeconds()) : Double.NaN).register(registry);
    }
}
