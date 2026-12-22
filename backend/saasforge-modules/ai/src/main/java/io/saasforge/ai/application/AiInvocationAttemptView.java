package io.saasforge.ai.application;

import java.time.Instant;

public record AiInvocationAttemptView(
        Long attemptId,
        int attemptNo,
        String status,
        String providerRequestId,
        String safeErrorCode,
        String summaryPayload,
        Instant startedAt,
        Instant finishedAt,
        Long durationMillis
) {
}
