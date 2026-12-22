package io.saasforge.retention.application;

import java.time.Instant;
import java.util.Objects;

public record RetentionHold(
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
    public RetentionHold {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (targetCode == null || targetCode.isBlank()) {
            throw new IllegalArgumentException("targetCode must not be blank");
        }
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw new IllegalArgumentException("reason must contain between 1 and 500 characters");
        }
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdBy, "createdBy must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        if (status == RetentionHoldStatus.ACTIVE && (releasedBy != null || releasedAt != null)) {
            throw new IllegalArgumentException("active hold must not have release fields");
        }
        if (status == RetentionHoldStatus.RELEASED && (releasedBy == null || releasedAt == null)) {
            throw new IllegalArgumentException("released hold requires release fields");
        }
    }

    public RetentionHold release(Long operatorId, Instant now) {
        if (status == RetentionHoldStatus.RELEASED) {
            return this;
        }
        return new RetentionHold(
                id,
                appId,
                tenantId,
                targetCode,
                resourceId,
                reason,
                RetentionHoldStatus.RELEASED,
                holdUntil,
                createdBy,
                createdAt,
                operatorId,
                now,
                versionNo + 1
        );
    }
}
