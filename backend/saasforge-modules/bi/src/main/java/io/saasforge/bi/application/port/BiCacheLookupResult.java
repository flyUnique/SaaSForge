package io.saasforge.bi.application.port;

import java.time.Instant;
import java.util.Objects;

public record BiCacheLookupResult(
        BiDatasetQueryResult result,
        boolean cacheHit,
        boolean cacheSkipped,
        Instant refreshedAt
) {

    public BiCacheLookupResult {
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(refreshedAt, "refreshedAt");
        if (cacheHit && cacheSkipped) {
            throw new IllegalArgumentException("cache hit cannot also be a cache skip");
        }
        if (!refreshedAt.equals(result.refreshedAt())) {
            throw new IllegalArgumentException("refreshedAt must come from the source result");
        }
    }

    public static BiCacheLookupResult of(BiDatasetQueryResult result, boolean cacheHit) {
        return new BiCacheLookupResult(result, cacheHit, false, result.refreshedAt());
    }

    public static BiCacheLookupResult skipped(BiDatasetQueryResult result) {
        return new BiCacheLookupResult(result, false, true, result.refreshedAt());
    }
}
