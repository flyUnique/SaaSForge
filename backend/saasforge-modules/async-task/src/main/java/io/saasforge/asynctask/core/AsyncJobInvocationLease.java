package io.saasforge.asynctask.core;

import io.saasforge.security.ExecutionScope;

import java.time.Instant;
import java.util.Objects;

/** Persisted execution identity captured at admission; it is never rebuilt from a later attempt. */
public record AsyncJobInvocationLease(
        Long tenantId,
        Long sourceAppId,
        Long jobId,
        int attempt,
        String invocationCode,
        Instant issuedAt,
        Instant expiresAt
) {
    public AsyncJobInvocationLease {
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        Objects.requireNonNull(jobId, "jobId must not be null");
        if (jobId <= 0 || attempt < 1) {
            throw new IllegalArgumentException("jobId and attempt must be positive");
        }
        if (invocationCode == null || invocationCode.isBlank()) {
            throw new IllegalArgumentException("invocationCode is required");
        }
        Objects.requireNonNull(issuedAt, "issuedAt must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        if (!expiresAt.isAfter(issuedAt)) {
            throw new IllegalArgumentException("expiresAt must be after issuedAt");
        }
    }
}
