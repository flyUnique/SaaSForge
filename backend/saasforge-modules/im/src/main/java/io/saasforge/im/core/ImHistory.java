package io.saasforge.im.core;

import java.time.Instant;

public record ImHistory(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long conversationId,
        String action,
        Long actorId,
        Long targetId,
        Instant occurredAt) {
}
