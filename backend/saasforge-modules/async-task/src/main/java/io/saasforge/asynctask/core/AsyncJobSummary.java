package io.saasforge.asynctask.core;

import io.saasforge.security.ExecutionScope;

import java.time.Instant;
import java.util.List;

/** Operational list projection. Never hydrate a partial aggregate for writes. */
public record AsyncJobSummary(
        Long tenantId, ExecutionScope executionScope, Long sourceAppId, Long jobId,
        String jobType, String bizType, String bizId, String idempotencyKey,
        AsyncJobStatus status, int maxAttempts, int attempts, int progressPercent,
        String progressDescription, String lastError, Instant nextRunAt,
        Instant cancellationRequestedAt, Instant createdAt, Instant updatedAt, long versionNo
) {
    public AsyncJobSummary {
        executionScope.validate(tenantId, sourceAppId);
    }

    public static AsyncJobSummary from(AsyncJob job) {
        return new AsyncJobSummary(job.tenantId(), job.executionScope(), job.sourceAppId(), job.jobId(),
                job.jobType(), job.bizType(), job.bizId(), job.idempotencyKey(), job.status(), job.maxAttempts(),
                job.attempts(), job.progressPercent(), job.progressDescription(), job.lastError(), job.nextRunAt(),
                job.cancellationRequestedAt(), job.createdAt(), job.updatedAt(), job.versionNo());
    }

    public record Page(List<AsyncJobSummary> items, long total) {
        public Page {
            items = List.copyOf(items);
            if (total < 0) throw new IllegalArgumentException("total must not be negative");
        }

        public static Page from(AsyncJobPage page) {
            return new Page(page.items().stream().map(AsyncJobSummary::from).toList(), page.total());
        }
    }
}
