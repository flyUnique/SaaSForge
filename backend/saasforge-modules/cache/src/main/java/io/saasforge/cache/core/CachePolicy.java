package io.saasforge.cache.core;

import java.time.Duration;
import java.util.Objects;

public record CachePolicy(CacheMode mode, Duration localTtl, Duration redisTtl, Duration negativeTtl,
                          int maximumEntries, long maximumWeightBytes, int maximumEntryBytes, boolean allowSourceFallback) {
    public CachePolicy {
        Objects.requireNonNull(mode); Objects.requireNonNull(localTtl); Objects.requireNonNull(redisTtl); Objects.requireNonNull(negativeTtl);
        if (localTtl.getNano() % 1000000 != 0 || redisTtl.getNano() % 1000000 != 0 || negativeTtl.getNano() % 1000000 != 0) {
            throw new IllegalArgumentException("Cache policy TTLs must use whole milliseconds");
        }
        if (localTtl.isNegative() || localTtl.isZero() || redisTtl.isNegative() || redisTtl.isZero()
                || negativeTtl.isNegative() || maximumEntries < 1 || maximumWeightBytes < 1 || maximumEntryBytes < 1
                || maximumEntryBytes > 1048576 || maximumEntryBytes > maximumWeightBytes
                || localTtl.compareTo(Duration.ofDays(1)) > 0 || redisTtl.compareTo(Duration.ofDays(1)) > 0) {
            throw new IllegalArgumentException("Invalid cache policy limits");
        }
    }
    public static CachePolicy off() { return new CachePolicy(CacheMode.OFF, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO, 100, 1048576, 1048576, true); }
    public void validate(CacheSceneDefinition<?, ?> scene, boolean redisAvailable) {
        if (!scene.allowedModes().contains(mode) || ((mode == CacheMode.REDIS || mode == CacheMode.TIERED) && !redisAvailable)
                || maximumEntries > scene.maximumEntries() || maximumWeightBytes > scene.maximumWeightBytes()
                || maximumEntryBytes > scene.maximumEntryBytes() || localTtl.compareTo(scene.maximumTtl()) > 0
                || redisTtl.compareTo(scene.maximumTtl()) > 0 || negativeTtl.compareTo(scene.maximumTtl()) > 0
                || (!scene.allowNegative() && !negativeTtl.isZero())) throw new IllegalArgumentException("Policy exceeds scene capabilities");
    }
}
