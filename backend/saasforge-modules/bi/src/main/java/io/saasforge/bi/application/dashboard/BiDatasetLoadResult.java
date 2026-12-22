package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.port.BiCacheLookupResult;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryResult;

import java.time.Instant;
import java.util.Objects;

public record BiDatasetLoadResult(
        BiDatasetQueryResult result,
        boolean cacheHit,
        Instant refreshedAt,
        BiDatasetExecutionStamp executionStamp
) {

    public BiDatasetLoadResult {
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(refreshedAt, "refreshedAt");
        Objects.requireNonNull(executionStamp, "executionStamp");
    }

    public static BiDatasetLoadResult loaded(
            BiDatasetQueryResult result,
            boolean cacheHit,
            Instant refreshedAt
    ) {
        return new BiDatasetLoadResult(result, cacheHit, refreshedAt,
                new BiDatasetExecutionStamp("0".repeat(64)));
    }

    public static BiDatasetLoadResult loaded(
            BiDatasetQueryResult result,
            boolean cacheHit,
            Instant refreshedAt,
            BiDatasetExecutionStamp executionStamp
    ) {
        return new BiDatasetLoadResult(result, cacheHit, refreshedAt, executionStamp);
    }

    public static BiDatasetLoadResult from(
            BiCacheLookupResult result,
            BiDatasetExecutionStamp executionStamp
    ) {
        Objects.requireNonNull(result, "result");
        return loaded(result.result(), result.cacheHit(), result.refreshedAt(), executionStamp);
    }

    public static BiDatasetLoadResult live(
            BiDatasetQueryResult result,
            BiDatasetExecutionStamp executionStamp
    ) {
        Objects.requireNonNull(result, "result");
        return loaded(result, false, result.refreshedAt(), executionStamp);
    }
}
