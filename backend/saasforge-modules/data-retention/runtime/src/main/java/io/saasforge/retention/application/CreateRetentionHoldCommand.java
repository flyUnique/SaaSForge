package io.saasforge.retention.application;

import java.time.Instant;

public record CreateRetentionHoldCommand(
        Long appId,
        Long tenantId,
        String targetCode,
        Long resourceId,
        String reason,
        Instant holdUntil
) {
}
