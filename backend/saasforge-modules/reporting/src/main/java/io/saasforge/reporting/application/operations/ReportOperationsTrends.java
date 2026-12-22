package io.saasforge.reporting.application.operations;

import java.time.Instant;
import java.util.List;

public record ReportOperationsTrends(List<Bucket> buckets) {
    public ReportOperationsTrends {
        buckets = List.copyOf(buckets == null ? List.of() : buckets);
    }

    public record Bucket(Instant bucketStart, long executions, long failedExecutions,
                         long exports, long snapshots, long snapshotBytes) { }
}
