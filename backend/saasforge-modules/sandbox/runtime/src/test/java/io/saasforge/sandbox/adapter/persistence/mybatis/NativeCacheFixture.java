package io.saasforge.sandbox.adapter.persistence.mybatis;

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import java.time.Clock;
import java.time.Duration;

final class NativeCacheFixture implements AutoCloseable {
    final CacheLoadCoordinator loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2));
    final java.util.concurrent.atomic.AtomicBoolean off = new java.util.concurrent.atomic.AtomicBoolean();
    final NativeMetadataContentCache cache;
    final java.util.List<io.saasforge.cache.core.CacheDataScope> observedScopes = new java.util.concurrent.CopyOnWriteArrayList<>();
    NativeCacheFixture() {
        var clock = Clock.systemUTC();
        cache = new NativeMetadataContentCache(new DefaultCacheGateway("native-intelligence-test",
                (scene, scope) -> { observedScopes.add(scope); return new ResolvedCachePolicy(off.get() ? io.saasforge.cache.core.CachePolicy.off() : io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxNativeMetadataDefinitions.PROFILE.scene().defaultPolicy(), off.get() ? "off" : "local"); },
                new CaffeineCacheLayer(clock, 16 * 1048576), null, loads, new SpringCacheReadGuard(), clock));
    }
    @Override public void close() { loads.close(); }
}
