package io.saasforge.cache.core;

import java.util.function.Supplier;

public interface CacheGateway {
    boolean enabled(CacheSceneDefinition<?, ?> scene, CacheDataScope scope);
    <K, V> CacheRead<V> getOrLoad(CacheSceneDefinition<K, V> scene, CacheDataScope scope, K key, Supplier<CacheLoadResult<V>> loader);
    <K, V> void invalidate(CacheSceneDefinition<K, V> scene, CacheDataScope scope, K key);
}
