package io.saasforge.reporting.application.operations;

import java.time.Instant;
import java.util.List;

public record ReportOperationsOverview(long activeExecutions, long activeExports, long recentFailures,
                                       Cache cache, List<Storage> storage, List<Failure> failures) {
    public ReportOperationsOverview {
        cache = cache == null ? Cache.empty() : cache;
        storage = List.copyOf(storage == null ? List.of() : storage);
        failures = List.copyOf(failures == null ? List.of() : failures);
    }

    public record Cache(long hits, long misses, long puts, long invalidations, long degraded,
                        long estimatedSize, double hitRate) {
        public static Cache empty() {
            return new Cache(0, 0, 0, 0, 0, 0, 0.0d);
        }
    }

    public record Storage(String storageType, long snapshotCount, long payloadBytes, long maxPayloadBytes) { }

    public record Failure(Long executionId, Long reportDefinitionId, String reportCode, String reportName,
                          Long reportVersionId, Integer reportRevisionNo, String reportVersionStatus,
                          String errorCode, Instant submittedAt, Instant finishedAt) { }
}
