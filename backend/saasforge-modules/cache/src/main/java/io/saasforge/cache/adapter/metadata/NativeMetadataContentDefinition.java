package io.saasforge.cache.adapter.metadata;

import io.saasforge.cache.adapter.serialization.JsonValueCodec;
import io.saasforge.cache.core.CacheSceneDefinition;
import io.saasforge.metadatachange.core.MetadataContentReference;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Resource-owned admission, revision and explicit body allowlist; no table knowledge in cache core. */
public record NativeMetadataContentDefinition<E>(String resourceType, String displayName,
        CacheSceneDefinition<MetadataContentReference, NativeMetadataBody> scene,
        List<MetadataBodyField<E>> fields, Function<E, MetadataContentReference> reference) {
    public NativeMetadataContentDefinition {
        if (resourceType == null || !resourceType.matches("[A-Z][A-Z0-9_]*")
                || displayName == null || displayName.isBlank()) throw new IllegalArgumentException("Resource description required");
        Objects.requireNonNull(scene, "scene"); Objects.requireNonNull(reference, "reference"); fields = List.copyOf(fields);
        if (!scene.exactReadOnlyContent() || fields.isEmpty() || columns(fields).size() != fields.size()) {
            throw new IllegalArgumentException("Distinct explicit body columns required");
        }
    }

    public static <E> NativeMetadataContentDefinition<E> create(String resourceType, String displayName,
            List<MetadataBodyField<E>> fields, Function<E, MetadataContentReference> reference) {
        return create(resourceType, displayName, "metadata-" + resourceType.toLowerCase(java.util.Locale.ROOT)
                .replace('_', '-') + "-content", fields, reference);
    }

    public static <E> NativeMetadataContentDefinition<E> create(String resourceType, String displayName, String sceneCode,
            List<MetadataBodyField<E>> fields, Function<E, MetadataContentReference> reference) {
        return new NativeMetadataContentDefinition<>(resourceType, displayName, CacheSceneDefinition.metadataContent(sceneCode,
                MetadataContentReference::cacheKey, new JsonValueCodec<>(NativeMetadataBody.class), 1048576, 2), fields, reference);
    }

    public Set<String> columns() { return columns(fields); }
    private static <E> Set<String> columns(List<MetadataBodyField<E>> fields) {
        return fields.stream().map(MetadataBodyField::column).collect(Collectors.toUnmodifiableSet());
    }

    NativeMetadataBody extract(E row, MetadataContentReference identity) {
        var values = new LinkedHashMap<String, String>();
        fields.forEach(field -> values.put(field.column(), field.read().apply(row)));
        return NativeMetadataBody.fromSource(identity.cacheKey(), values);
    }

    boolean matches(NativeMetadataBody body, MetadataContentReference identity) {
        return body != null && body.referenceKey().equals(identity.cacheKey()) && body.fields().keySet().equals(columns()) && body.intact();
    }

    E hydrate(E header, NativeMetadataBody body) {
        fields.forEach(field -> field.write().accept(header, body.fields().get(field.column())));
        return header;
    }
}
