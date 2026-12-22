package io.saasforge.bi.application.dataset;

import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;

import java.time.Instant;
import java.util.Objects;

public record PublishedBiDatasetReadResult(
        BiDatasetVersion datasetVersion,
        BiDatasetQueryResult result,
        boolean cacheHit,
        Instant refreshedAt,
        BiDatasetExecutionStamp executionStamp
) {
    public PublishedBiDatasetReadResult {
        Objects.requireNonNull(datasetVersion, "datasetVersion");
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(refreshedAt, "refreshedAt");
        Objects.requireNonNull(executionStamp, "executionStamp");
    }
}
