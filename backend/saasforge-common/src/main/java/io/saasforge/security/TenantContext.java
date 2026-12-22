package io.saasforge.security;

import java.util.Objects;

public record TenantContext(
        Long tenantId,
        String tenantCode,
        String tenantType,
        String tenantName,
        long tenantVersion
) {
    public TenantContext {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (tenantCode == null || tenantCode.isBlank()) {
            throw new IllegalArgumentException("tenantCode must not be blank");
        }
        if (tenantType == null || tenantType.isBlank()) {
            throw new IllegalArgumentException("tenantType must not be blank");
        }
        if (tenantVersion < 0) {
            throw new IllegalArgumentException("tenantVersion must not be negative");
        }
    }
}
