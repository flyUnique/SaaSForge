package io.saasforge.cache.adapter.metadata;

import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.cache.core.CacheGateway;
import io.saasforge.cache.core.CacheLoadResult;
import io.saasforge.metadatachange.core.MetadataContentReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/** Descriptor SQL remains authoritative. Only explicit exact bodies cross the shared cache boundary. */
public final class NativeMetadataContentCache {
    private final CacheGateway gateway;

    public NativeMetadataContentCache(CacheGateway gateway) { this.gateway = Objects.requireNonNull(gateway, "gateway"); }

    public static CacheDataScope scope(MetadataContentReference reference) {
        return switch (reference.identity().scope()) {
            case APP -> CacheDataScope.app(reference.identity().appId());
            case TENANT -> CacheDataScope.tenant(reference.identity().appId(), reference.identity().tenantId());
            case GLOBAL -> CacheDataScope.global();
        };
    }

    public <E> E read(NativeMetadataContentDefinition<E> definition, CacheDataScope requestScope,
            Supplier<E> direct, Supplier<E> descriptor,
            Function<List<MetadataContentReference>, List<E>> exactBodies) {
        var rows = readAll(definition, requestScope, () -> singleton(direct.get()), () -> singleton(descriptor.get()), exactBodies);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static <E> List<E> singleton(E value) { return value == null ? List.of() : List.of(value); }

    public <E> List<E> readAll(NativeMetadataContentDefinition<E> definition, CacheDataScope requestScope,
            Supplier<List<E>> direct, Supplier<List<E>> descriptors,
            Function<List<MetadataContentReference>, List<E>> exactBodies) {
        Objects.requireNonNull(definition); Objects.requireNonNull(requestScope); Objects.requireNonNull(direct);
        Objects.requireNonNull(descriptors); Objects.requireNonNull(exactBodies);
        if (!gateway.enabled(definition.scene(), requestScope)) return direct.get();
        for (int attempt = 0; attempt < 2; attempt++) {
            List<E> headers = List.copyOf(descriptors.get());
            if (headers.isEmpty()) return headers;
            List<MetadataContentReference> references = headers.stream().map(definition.reference()).toList();
            // Unqualified content has no trustworthy revision; do not invent one or warm a partial batch.
            if (references.stream().anyMatch(Objects::isNull)) return direct.get();
            var batch = new ExactBatch<>(definition, references, exactBodies);
            var content = new RevisionedContentCache<>(definition.scene(), gateway, NativeMetadataContentCache::scope);
            List<E> result = new ArrayList<>(headers.size());
            for (int index = 0; index < headers.size(); index++) {
                var reference = references.get(index);
                var loaded = content.load(reference, () -> batch.load(reference));
                if (!loaded.found()) break;
                if (!definition.matches(loaded.value(), reference)) {
                    gateway.invalidate(definition.scene(), scope(reference), reference);
                    break;
                }
                result.add(definition.hydrate(headers.get(index), loaded.value()));
            }
            if (result.size() == headers.size()) return List.copyOf(result);
        }
        return direct.get();
    }

    /** Initialize on the first miss: one owner-scoped exact batch, including all selected versions. */
    private static final class ExactBatch<E> {
        private final NativeMetadataContentDefinition<E> definition;
        private final List<MetadataContentReference> references;
        private final Function<List<MetadataContentReference>, List<E>> source;
        private final java.util.Set<MetadataContentReference> selectedReferences;
        private Map<MetadataContentReference, NativeMetadataBody> values;

        ExactBatch(NativeMetadataContentDefinition<E> definition, List<MetadataContentReference> references,
                Function<List<MetadataContentReference>, List<E>> source) {
            this.definition = definition; this.references = references; this.source = source; this.selectedReferences = java.util.Set.copyOf(references);
        }

        synchronized CacheLoadResult<NativeMetadataBody> load(MetadataContentReference selected) {
            if (values == null) {
                var loaded = new LinkedHashMap<MetadataContentReference, NativeMetadataBody>();
                for (E row : source.apply(references)) {
                    var actual = definition.reference().apply(row);
                    if (actual != null && selectedReferences.contains(actual)) {
                        if (loaded.putIfAbsent(actual, definition.extract(row, actual)) != null) {
                            throw new IllegalStateException("Duplicate exact metadata body");
                        }
                    }
                }
                values = loaded;
            }
            var body = values.get(selected);
            return body == null ? CacheLoadResult.absent() : CacheLoadResult.found(body);
        }
    }
}
