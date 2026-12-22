package io.saasforge.retention.application;

import java.util.Objects;

public record RetentionHoldPageQuery(
        Long appId,
        Long tenantId,
        String targetCode,
        RetentionHoldStatus status,
        int pageNo,
        int pageSize
) {
    public RetentionHoldPageQuery {
        Objects.requireNonNull(appId, "appId must not be null");
        if (targetCode != null && targetCode.isBlank()) {
            throw new IllegalArgumentException("targetCode must not be blank");
        }
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize must be between 1 and 100");
        }
    }

    public long offset() {
        return (long) (pageNo - 1) * pageSize;
    }
}
