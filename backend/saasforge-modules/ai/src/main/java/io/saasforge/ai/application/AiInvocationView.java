package io.saasforge.ai.application;

import java.time.Instant;

public record AiInvocationView(
        Long invocationId,
        String invocationType,
        String useCaseCode,
        String bizType,
        String bizId,
        Integer templateVersion,
        String providerCode,
        String modelName,
        Long asyncJobId,
        String providerRequestId,
        String providerErrorCode,
        String resultSummaryPayload,
        String result,
        String request,
        AiInvocationRequestStatus requestStatus,
        String status,
        int attemptCount,
        Instant leaseExpiresAt,
        Instant nextAttemptAt,
        Instant lastAttemptAt,
        Instant retentionExpiresAt,
        Instant createdAt,
        Instant completedAt,
        Instant updatedAt
) {
}
