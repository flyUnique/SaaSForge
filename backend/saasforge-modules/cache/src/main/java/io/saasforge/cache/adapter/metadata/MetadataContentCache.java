package io.saasforge.cache.adapter.metadata;

import io.saasforge.cache.adapter.serialization.JsonValueCodec;
import io.saasforge.cache.core.CacheGateway;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.cache.core.CacheLoadResult;
import io.saasforge.cache.core.CacheRead;
import io.saasforge.cache.core.CacheSceneDefinition;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.port.MetadataSnapshotCache;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Reuses cache policy/layers for exact content only. The caller reauthorizes and resolves the reference
 * on every request before invoking this bridge. It must never cache authorization or routing here.
 * The loader must read the exact content revision; null is absence, never a fallback to latest.
 */
public final class MetadataContentCache implements MetadataSnapshotCache {
    public static final CacheSceneDefinition<MetadataContentReference, MetadataSnapshot> SCENE = scene("metadata-version-content");
    private final CacheGateway gateway;

    public MetadataContentCache(CacheGateway gateway) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
    }

    /** Register the returned scene in the owning resource configuration; exact content defaults to LOCAL. */
    public static CacheSceneDefinition<MetadataContentReference, MetadataSnapshot> scene(String code) {
        return CacheSceneDefinition.metadataContent(code, MetadataContentReference::cacheKey,
                new JsonValueCodec<>(MetadataSnapshot.class), 524288);
    }

    @Override public MetadataSnapshot load(MetadataContentReference reference, Supplier<MetadataSnapshot> loader) {
        return load(SCENE, reference, loader).value();
    }

    public CacheRead<MetadataSnapshot> load(CacheSceneDefinition<MetadataContentReference, MetadataSnapshot> scene,
            MetadataContentReference reference, Supplier<MetadataSnapshot> loader) {
        Objects.requireNonNull(scene, "scene");
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(loader, "loader");
        CacheRead<MetadataSnapshot> result = gateway.getOrLoad(scene, scope(reference), reference, () -> {
            MetadataSnapshot content = loader.get();
            if (content == null) return CacheLoadResult.absent();
            reference.requireMatches(content);
            return CacheLoadResult.found(content);
        });
        if (result.found()) {
            try {
                reference.requireMatches(result.value());
            } catch (IllegalStateException mismatch) {
                gateway.invalidate(scene, scope(reference), reference);
                throw mismatch;
            }
        }
        return result;
    }

    private static CacheDataScope scope(MetadataContentReference reference) {
        return NativeMetadataContentCache.scope(reference);
    }

}
