package io.saasforge.im.core;

import java.time.Instant;

public record ImParticipant(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long conversationId,
        Long principalId,
        boolean handler,
        boolean active,
        long readSequence,
        Long boundBy,
        Long unboundBy,
        Long readBy,
        Instant boundAt,
        Instant unboundAt,
        Instant readAt) {
}
