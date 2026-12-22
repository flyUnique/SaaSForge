package io.saasforge.cache.core;

import java.util.Objects;

public record CacheLoadResult<V>(boolean found, V value) {
    public CacheLoadResult {
        if (found) Objects.requireNonNull(value, "Found result requires value");
        else if (value != null) throw new IllegalArgumentException("Absent result cannot have value");
    }
    public static <V> CacheLoadResult<V> found(V value) { return new CacheLoadResult<>(true, value); }
    public static <V> CacheLoadResult<V> absent() { return new CacheLoadResult<>(false, null); }
}
