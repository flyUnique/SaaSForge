package io.saasforge.cache.core;

import java.util.Objects;

public record ResolvedCachePolicy(CachePolicy policy, String generation) {
    public ResolvedCachePolicy { Objects.requireNonNull(policy); if (generation == null || generation.isBlank()) throw new IllegalArgumentException("Policy generation required"); }
}
