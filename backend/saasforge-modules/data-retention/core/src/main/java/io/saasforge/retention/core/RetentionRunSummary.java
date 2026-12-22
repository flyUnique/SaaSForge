package io.saasforge.retention.core;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record RetentionRunSummary(
        boolean dryRun,
        Instant startedAt,
        Instant finishedAt,
        long tenantCount,
        long candidateCount,
        long deletedCount,
        long heldCount,
        long blockedCount,
        long failedTargetCount,
        boolean truncated,
        Map<String, RetentionTargetSummary> targets
) {
    public RetentionRunSummary {
        Objects.requireNonNull(startedAt, "startedAt must not be null");
        Objects.requireNonNull(finishedAt, "finishedAt must not be null");
        if (finishedAt.isBefore(startedAt)) {
            throw new IllegalArgumentException("finishedAt must not be before startedAt");
        }
        if (tenantCount < 0 || candidateCount < 0 || deletedCount < 0
                || heldCount < 0 || blockedCount < 0 || failedTargetCount < 0) {
            throw new IllegalArgumentException("summary counts must not be negative");
        }
        targets = Map.copyOf(Objects.requireNonNull(targets, "targets must not be null"));
    }
}
