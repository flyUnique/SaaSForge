package io.saasforge.cache.core;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/** V and values returned by its codec must be deeply immutable: concurrent misses share the source result. */
public record CacheSceneDefinition<K, V>(String code, Set<CacheMode> allowedModes, int codecVersion,
        KeyEncoder<K> keyEncoder, ValueCodec<V> valueCodec, boolean allowNegative, Duration maximumTtl,
        int maximumEntries, long maximumWeightBytes, int maximumEntryBytes, CachePolicy defaultPolicy,
        boolean exactReadOnlyContent) {
    public CacheSceneDefinition {
        if (code == null || !code.matches("[a-z][a-z0-9-]{0,63}") || codecVersion < 1 || maximumEntries < 1
                || maximumWeightBytes < 1 || maximumEntryBytes < 1 || maximumEntryBytes > 1048576
                || maximumEntryBytes > maximumWeightBytes) throw new IllegalArgumentException("Invalid cache scene limits");
        allowedModes = Set.copyOf(allowedModes);
        if (!allowedModes.contains(CacheMode.OFF)) throw new IllegalArgumentException("OFF must be allowed");
        Objects.requireNonNull(keyEncoder); Objects.requireNonNull(valueCodec); Objects.requireNonNull(maximumTtl);
        if (maximumTtl.isNegative() || maximumTtl.isZero() || maximumTtl.compareTo(Duration.ofDays(1)) > 0) throw new IllegalArgumentException("Cache TTL must be within one day");
        Objects.requireNonNull(defaultPolicy, "defaultPolicy");
        if (defaultPolicy.mode() != CacheMode.OFF && defaultPolicy.mode() != CacheMode.LOCAL) {
            throw new IllegalArgumentException("Scene defaults must not require Redis");
        }
        if (defaultPolicy.mode() != CacheMode.OFF) {
            if (!allowedModes.contains(defaultPolicy.mode()) || defaultPolicy.maximumEntries() > maximumEntries
                    || defaultPolicy.maximumWeightBytes() > maximumWeightBytes || defaultPolicy.maximumEntryBytes() > maximumEntryBytes
                    || defaultPolicy.localTtl().compareTo(maximumTtl) > 0 || defaultPolicy.redisTtl().compareTo(maximumTtl) > 0
                    || !defaultPolicy.negativeTtl().isZero()) {
                throw new IllegalArgumentException("Scene default exceeds capabilities");
            }
        }
    }

    /** Shared defaults for exact metadata content; the caller resolves authority and revision first. */
    public static <K, V> CacheSceneDefinition<K, V> metadataContent(String code, KeyEncoder<K> keys,
            ValueCodec<V> values, int maximumEntryBytes) {
        return metadataContent(code, keys, values, maximumEntryBytes, 1);
    }

    /** Explicit serialized schema identity, sharing the same bounded metadata defaults. */
    public static <K, V> CacheSceneDefinition<K, V> metadataContent(String code, KeyEncoder<K> keys,
            ValueCodec<V> values, int maximumEntryBytes, int codecVersion) {
        return new CacheSceneDefinition<>(code, Set.of(CacheMode.values()), codecVersion, keys, values,
                false, Duration.ofMinutes(5), 10000, 16777216, maximumEntryBytes,
                new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(60), Duration.ofSeconds(300), Duration.ZERO,
                        10000, 16777216, Math.min(524288, maximumEntryBytes), true), true);
    }
}
