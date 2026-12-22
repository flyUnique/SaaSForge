package io.saasforge.cache.adapter.metrics;

import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.cache.core.CacheGateway;
import io.saasforge.cache.core.CacheLoadResult;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicyResolver;
import io.saasforge.cache.core.CacheRead;
import io.saasforge.cache.core.CacheSceneDefinition;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.port.CacheMetrics;
import java.util.function.Supplier;

public final class MeteredCacheGateway implements CacheGateway {
    private final CacheGateway delegate;
    private final CacheSceneRegistry scenes;
    private final CachePolicyResolver policies;
    private final CacheMetrics metrics;
    public MeteredCacheGateway(CacheGateway delegate, CacheSceneRegistry scenes, CachePolicyResolver policies, CacheMetrics metrics) {
        this.delegate = delegate; this.scenes = scenes; this.policies = policies; this.metrics = metrics;
    }
    @Override public boolean enabled(CacheSceneDefinition<?, ?> scene, CacheDataScope scope) {
        if (scenes.require(scene.code()) != scene) throw new IllegalArgumentException("Use the registered scene instance");
        return delegate.enabled(scene, scope);
    }
    @Override public <K, V> CacheRead<V> getOrLoad(CacheSceneDefinition<K, V> scene, CacheDataScope scope, K key, Supplier<CacheLoadResult<V>> loader) {
        if (scenes.require(scene.code()) != scene) throw new IllegalArgumentException("Use the registered scene instance");
        CacheMode mode = policies.resolve(scene.code(), scope).policy().mode(); long start = System.nanoTime();
        try {
            var result = delegate.getOrLoad(scene, scope, key, () -> {
                long sourceStart = System.nanoTime();
                try { var value = loader.get(); record(scene.code(), mode, "source", value.found() ? "found" : "absent", sourceStart); return value; }
                catch (RuntimeException failure) { record(scene.code(), mode, "source", "failure", sourceStart); throw failure; }
            });
            record(scene.code(), mode, "read", result.origin().name(), start); return result;
        } catch (RuntimeException failure) { record(scene.code(), mode, "read", "failure", start); throw failure; }
    }
    @Override public <K, V> void invalidate(CacheSceneDefinition<K, V> scene, CacheDataScope scope, K key) {
        if (scenes.require(scene.code()) != scene) throw new IllegalArgumentException("Use registered scene");
        CacheMode mode = policies.resolve(scene.code(), scope).policy().mode(); long start = System.nanoTime();
        try { delegate.invalidate(scene, scope, key); record(scene.code(), mode, "invalidate", "success", start); }
        catch (RuntimeException failure) { record(scene.code(), mode, "invalidate", "failure", start); throw failure; }
    }
    private void record(String scene, CacheMode mode, String operation, String result, long start) {
        try { metrics.record(scene, mode, operation, result, System.nanoTime() - start); } catch (RuntimeException ignored) { /* Observability must not change source results. */ }
    }
}
