package io.saasforge.im.core;

import java.time.Instant;

public record ImDispatch(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long conversationId,
        Long messageId,
        Long requestedBy,
        Long sessionId,
        String identityReference,
        Long externalBindingId,
        ImDispatchState state,
        Long threadId,
        Long runId,
        String claimToken,
        Instant claimUntil,
        Instant nextAttemptAt,
        int attempts,
        boolean cancelRequested,
        Long cancelRequestedBy,
        Long cancelSessionId,
        String cancelIdentityReference,
        String failureCode,
        long version,
        Instant createdAt) {
}
