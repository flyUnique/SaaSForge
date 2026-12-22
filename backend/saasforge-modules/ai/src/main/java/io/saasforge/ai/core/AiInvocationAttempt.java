package io.saasforge.ai.core;

import java.time.Instant;
import java.util.Objects;

public record AiInvocationAttempt(
        Long id,
        Long sourceAppId,
        Long tenantId,
        Long invocationId,
        int attemptNo,
        AiInvocationAttemptStatus status,
        String providerRequestId,
        String safeErrorCode,
        String summaryPayload,
        Instant startedAt,
        Instant finishedAt,
        Long durationMillis
) {
    public AiInvocationAttempt {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(invocationId, "invocationId must not be null");
        if (attemptNo < 1) {
            throw new IllegalArgumentException("attemptNo must be at least 1");
        }
        Objects.requireNonNull(status, "status must not be null");
        summaryPayload = summaryPayload == null || summaryPayload.isBlank() ? "{}" : summaryPayload;
        Objects.requireNonNull(startedAt, "startedAt must not be null");
        if (status == AiInvocationAttemptStatus.RUNNING) {
            if (finishedAt != null || durationMillis != null) {
                throw new IllegalArgumentException("running attempt must not be finished");
            }
        } else if (finishedAt == null || durationMillis == null || durationMillis < 0) {
            throw new IllegalArgumentException("terminal attempt must have a non-negative duration");
        }
    }
}
