package io.saasforge.app.retention.web;

import io.saasforge.retention.application.RetentionHold;
import io.saasforge.retention.application.RetentionHoldStatus;

import java.time.Instant;

public record DataRetentionHoldResponse(
        Long id,
        Long appId,
        Long tenantId,
        String targetCode,
        Long resourceId,
        String reason,
        RetentionHoldStatus status,
        Instant holdUntil,
        Long createdBy,
        Instant createdAt,
        Long releasedBy,
        Instant releasedAt,
        long versionNo
) {
    public static DataRetentionHoldResponse from(RetentionHold hold) {
        return new DataRetentionHoldResponse(
                hold.id(),
                hold.appId(),
                hold.tenantId(),
                hold.targetCode(),
                hold.resourceId(),
                hold.reason(),
                hold.status(),
                hold.holdUntil(),
                hold.createdBy(),
                hold.createdAt(),
                hold.releasedBy(),
                hold.releasedAt(),
                hold.versionNo()
        );
    }
}
