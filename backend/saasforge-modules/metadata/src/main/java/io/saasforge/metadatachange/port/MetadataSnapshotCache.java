package io.saasforge.metadatachange.port;

import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataSnapshot;

import java.util.function.Supplier;

/** Exact content only. Resource ownership, authorization, revision and lifecycle are checked by the caller. */
@FunctionalInterface
public interface MetadataSnapshotCache {
    MetadataSnapshot load(MetadataContentReference reference, Supplier<MetadataSnapshot> loader);

    static MetadataSnapshotCache direct() { return (reference, loader) -> loader.get(); }
}
