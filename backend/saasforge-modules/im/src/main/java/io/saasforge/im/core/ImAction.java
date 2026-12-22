package io.saasforge.im.core;

import java.time.Instant;

public record ImAction(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long conversationId,
        Long subjectId,
        Long runId,
        Long approvalId,
        Instant expiresAt,
        Long createdBy,
        Instant createdAt,
        Long claimedBy,
        Instant claimedAt) {
}
