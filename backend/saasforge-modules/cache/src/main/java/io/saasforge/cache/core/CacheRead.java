package io.saasforge.cache.core;

import java.time.Instant;

public record CacheRead<V>(boolean found, V value, Origin origin, Instant sourceObservedAt, Instant hardExpiresAt) {
    public enum Origin { SOURCE, L1, L2 }
}
