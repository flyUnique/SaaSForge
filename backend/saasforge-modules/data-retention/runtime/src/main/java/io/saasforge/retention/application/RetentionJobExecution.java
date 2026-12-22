package io.saasforge.retention.application;

import io.saasforge.security.ExecutionScope;

import java.time.Instant;
import java.util.Objects;

/** Trusted persisted cleanup job and the live worker attempt; snapshot time is fixed for the entire scan. */
public record RetentionJobExecution(ExecutionScope executionScope, Long tenantId, Long sourceAppId, Long jobId,
                                    int attempt, Instant runNow, Instant timeoutAt, Instant startedAt) {
    public RetentionJobExecution(ExecutionScope executionScope, Long tenantId, Long sourceAppId, Long jobId,
            int attempt, Instant runNow, Instant timeoutAt) {
        this(executionScope, tenantId, sourceAppId, jobId, attempt, runNow, timeoutAt, null);
    }
    public RetentionJobExecution(ExecutionScope executionScope, Long tenantId, Long sourceAppId, Long jobId, int attempt, Instant runNow) {
        this(executionScope, tenantId, sourceAppId, jobId, attempt, runNow, null);
    }
    public RetentionJobExecution {
        Objects.requireNonNull(executionScope, "executionScope must not be null");
        Objects.requireNonNull(runNow, "runNow must not be null");
        executionScope.validate(tenantId, sourceAppId);
        if (jobId == null || jobId <= 0 || attempt < 1) {
            throw new IllegalArgumentException("invalid persisted cleanup execution");
        }
    }
}
