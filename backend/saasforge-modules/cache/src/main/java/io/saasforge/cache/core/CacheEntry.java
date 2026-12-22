package io.saasforge.cache.core;

import java.time.Instant;
import java.util.Objects;

public record CacheEntry(boolean found, byte[] bytes, Instant observedAt, Instant hardExpiresAt, int codecVersion) {
    public CacheEntry {
        bytes = Objects.requireNonNull(bytes).clone(); Objects.requireNonNull(observedAt); Objects.requireNonNull(hardExpiresAt);
        if (codecVersion < 1 || hardExpiresAt.isBefore(observedAt) || !found && bytes.length != 0) throw new IllegalArgumentException("Invalid cache entry");
    }
    @Override public byte[] bytes() { return bytes.clone(); }
    public int weight() { return bytes.length + 256; }
}
