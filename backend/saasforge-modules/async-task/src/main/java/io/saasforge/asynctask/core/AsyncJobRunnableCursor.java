package io.saasforge.asynctask.core;

import java.time.Instant;
import java.util.Objects;

/** Stable keyset cursor for the runnable-job priority order. */
public record AsyncJobRunnableCursor(int priority, Instant nextRunAt, Instant createdAt, Long jobId) {

    public AsyncJobRunnableCursor {
        nextRunAt = Objects.requireNonNull(nextRunAt, "nextRunAt must not be null");
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        jobId = Objects.requireNonNull(jobId, "jobId must not be null");
    }

    public static AsyncJobRunnableCursor from(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        return new AsyncJobRunnableCursor(job.priority(), job.nextRunAt(), job.createdAt(), job.jobId());
    }

    public boolean precedes(AsyncJob candidate) {
        Objects.requireNonNull(candidate, "candidate must not be null");
        if (priority != candidate.priority()) {
            return priority > candidate.priority();
        }
        int nextRunComparison = nextRunAt.compareTo(candidate.nextRunAt());
        if (nextRunComparison != 0) {
            return nextRunComparison < 0;
        }
        int createdComparison = createdAt.compareTo(candidate.createdAt());
        if (createdComparison != 0) {
            return createdComparison < 0;
        }
        return jobId < candidate.jobId();
    }
}
