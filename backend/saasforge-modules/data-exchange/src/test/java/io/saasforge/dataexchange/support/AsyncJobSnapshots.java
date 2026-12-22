package io.saasforge.dataexchange.support;

import io.saasforge.asynctask.core.AsyncJob;

/** Detached persisted state for optimistic-lock regression fixtures. */
public final class AsyncJobSnapshots {
    private AsyncJobSnapshots() {
    }

    public static AsyncJob snapshot(AsyncJob job) {
        return withBusinessReference(job, job.bizType(), job.bizId());
    }

    public static AsyncJob withBusinessReference(AsyncJob job, String bizType, String bizId) {
        return AsyncJob.rehydrate(
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.requestedBy(),
                job.jobType(),
                bizType,
                bizId,
                job.payload(),
                job.maxAttempts(),
                job.idempotencyKey(),
                job.triggerMode(),
                job.priority(),
                job.timeoutAt(),
                job.traceId(),
                job.createdAt(),
                job.steps(),
                job.status(),
                job.attempts(),
                job.progressPercent(),
                job.progressDescription(),
                job.resultPayload(),
                job.lastError(),
                job.nextRunAt(),
                job.startedAt(),
                job.finishedAt(),
                job.updatedAt(),
                job.versionNo(),
                job.cancellationRequestedAt(),
                job.retryOnTimeout(),
                job.retryBaselineAttempt(),
                job.queuedTimeoutCount(),
                job.executionScope()
        );
    }
}
