package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadatarelease.port.MetadataApplicationContributor;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class MetadataApplicationRegistry {
    private final Map<String, MetadataApplicationContributor> contributors;
    public MetadataApplicationRegistry(Collection<? extends MetadataApplicationContributor> contributors) {
        Map<String, MetadataApplicationContributor> indexed = new LinkedHashMap<>();
        contributors.forEach(value -> {
            Objects.requireNonNull(value);
            if (value.contractVersion() == null || value.contractVersion().isBlank())
                throw new IllegalArgumentException("METADATA_APPLICATION_CONTRACT_INVALID");
            if (indexed.putIfAbsent(value.resourceType(), value) != null)
                throw new IllegalArgumentException("DUPLICATE_METADATA_APPLICATION_CONTRIBUTOR");
        });
        this.contributors = Map.copyOf(indexed);
    }
    public MetadataApplicationContributor require(String type) {
        var result = contributors.get(type);
        if (result == null) throw new IllegalArgumentException("METADATA_APPLICATION_TYPE_UNSUPPORTED");
        return result;
    }
}
