package io.saasforge.retention.core;

import java.util.List;
import java.util.Objects;

public record RetentionTenantPage(List<Long> tenantIds, Long nextAfterTenantId, boolean hasMore) {
    public RetentionTenantPage {
        tenantIds = List.copyOf(Objects.requireNonNull(tenantIds, "tenantIds must not be null"));
        if (tenantIds.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("tenantIds must not contain null values");
        }
        if (hasMore && nextAfterTenantId == null) {
            throw new IllegalArgumentException("nextAfterTenantId is required when hasMore is true");
        }
    }
}
