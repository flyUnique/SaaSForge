package io.saasforge.cache.core;

import io.saasforge.metadata.MetadataScope;
import java.util.Objects;

public record CachePolicyMutation(MetadataScope scope, String sceneCode, CachePolicy policy, long expectedVersion) {
    public CachePolicyMutation {
        Objects.requireNonNull(scope); Objects.requireNonNull(policy);
        CachePolicyScope.requireSupported(scope);
        if (sceneCode == null || !sceneCode.matches("[a-z][a-z0-9-]{0,63}") || expectedVersion < 0) throw new IllegalArgumentException("Invalid policy mutation");
    }
}
