package io.saasforge.cache.adapter.metadata;

import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.cache.core.CacheGateway;
import io.saasforge.cache.core.CacheLoadResult;
import io.saasforge.cache.core.CacheRead;
import io.saasforge.cache.core.CacheSceneDefinition;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/** Typed exact content access after the owning repository has selected a real scoped revision. */
public class RevisionedContentCache<K, V> {
    private final CacheSceneDefinition<K, V> scene;
    private final CacheGateway gateway;
    private final Function<K, CacheDataScope> scope;

    protected RevisionedContentCache(CacheSceneDefinition<K, V> scene, CacheGateway gateway,
            Function<K, CacheDataScope> scope) {
        this.scene = Objects.requireNonNull(scene);
        this.gateway = Objects.requireNonNull(gateway);
        this.scope = Objects.requireNonNull(scope);
        if (!scene.exactReadOnlyContent()) throw new IllegalArgumentException("Exact content scene required");
    }

    public final boolean enabled(Long appId) {
        return appId != null && appId > 0 && gateway.enabled(scene, CacheDataScope.app(appId));
    }

    public final boolean enabledFor(CacheDataScope scope) {
        return gateway.enabled(scene, Objects.requireNonNull(scope, "scope"));
    }

    public final CacheRead<V> load(K identity, Supplier<CacheLoadResult<V>> loader) {
        return gateway.getOrLoad(scene, scope.apply(Objects.requireNonNull(identity)), identity, loader);
    }
}
