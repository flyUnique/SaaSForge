package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class MetadataTypeRegistry {
    private final Map<String, MetadataTypeDescriptor> descriptors;

    public MetadataTypeRegistry(Collection<MetadataTypeDescriptor> descriptors) {
        Map<String, MetadataTypeDescriptor> indexed = new LinkedHashMap<>();
        for (MetadataTypeDescriptor descriptor : Objects.requireNonNull(descriptors, "descriptors")) {
            Objects.requireNonNull(descriptor, "descriptor");
            if (indexed.putIfAbsent(descriptor.resourceType(), descriptor) != null) {
                throw new IllegalArgumentException("DUPLICATE_METADATA_CONTRIBUTOR");
            }
        }
        this.descriptors = Map.copyOf(indexed);
    }

    public MetadataTypeDescriptor require(ArtifactKey key) {
        Objects.requireNonNull(key, "key");
        MetadataTypeDescriptor descriptor = descriptors.get(key.resourceType());
        if (descriptor == null) {
            throw new IllegalArgumentException("UNSUPPORTED_DEPENDENCY_TYPE");
        }
        if (!descriptor.scopes().contains(key.metadataScope())) {
            throw new IllegalArgumentException("RELEASE_TYPE_SCOPE_UNSUPPORTED");
        }
        return descriptor;
    }

    public List<MetadataTypeDescriptor> descriptors() {
        return descriptors.values().stream().sorted(Comparator.comparing(MetadataTypeDescriptor::resourceType)).toList();
    }
}
