package io.saasforge.asynctask.core;

import io.saasforge.security.ExecutionScope;

import java.time.Instant;

/** Shared local/remote invocation fence, including persisted evidence for the claimed attempt. */
public final class AsyncJobInvocationFence {
    private AsyncJobInvocationFence() {
    }

    public static void requireIdentity(AsyncJob job, AsyncJobInvocationLease lease, Instant now) {
        if (job.executionScope() != ExecutionScope.APP
                || !job.tenantId().equals(lease.tenantId())
                || !job.sourceAppId().equals(lease.sourceAppId())) {
            throw failure(AsyncJobWritebackFailure.FORBIDDEN, "async job source app or tenant does not match");
        }
        if (now.isBefore(lease.issuedAt())) {
            throw failure(AsyncJobWritebackFailure.UNAUTHORIZED, "async job invocation is not active");
        }
        if (!now.isBefore(lease.expiresAt()) || job.timeoutAt() != null && !now.isBefore(job.timeoutAt())) {
            throw failure(AsyncJobWritebackFailure.GONE, "async job invocation has expired");
        }
        if (job.timeoutAt() != null && lease.expiresAt().isAfter(job.timeoutAt())) {
            throw failure(AsyncJobWritebackFailure.STATE_CONFLICT, "async job execution lease is no longer current");
        }
        if (job.attempts() != lease.attempt() || !hasInvocationEvidence(job, lease.invocationCode())) {
            throw failure(AsyncJobWritebackFailure.STATE_CONFLICT, "async job invocation or attempt is not current");
        }
        if (job.cancellationRequestedAt() != null) {
            throw failure(AsyncJobWritebackFailure.GONE, "async job cancellation has been requested");
        }
    }

    public static boolean hasInvocationEvidence(AsyncJob job, String invocationCode) {
        String preparePrefix = "prepare-cloud-function-" + job.attempts() + "-";
        String submitPrefix = "submit-cloud-function-" + job.attempts() + "-";
        return job.steps().stream()
                .filter(step -> step.stepName().startsWith(preparePrefix) || step.stepName().startsWith(submitPrefix))
                .map(AsyncJobStep::resultPayload)
                .map(payload -> payload.get("invocationCode"))
                .anyMatch(invocationCode::equals);
    }

    private static AsyncJobWritebackException failure(AsyncJobWritebackFailure failure, String message) {
        return new AsyncJobWritebackException(failure, message);
    }
}
