package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.formula.ReportTable;

import java.time.Instant;
import java.util.Objects;

public record ReportDatasetLoadResult(
        Long datasetVersionId,
        ReportTable table,
        boolean cacheHit,
        Instant refreshedAt,
        String executionStamp
) {
    public ReportDatasetLoadResult {
        Objects.requireNonNull(datasetVersionId, "datasetVersionId");
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(refreshedAt, "refreshedAt");
        Objects.requireNonNull(executionStamp, "executionStamp");
    }
}
