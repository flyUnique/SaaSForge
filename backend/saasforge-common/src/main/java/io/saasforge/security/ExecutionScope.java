package io.saasforge.security;

import java.util.Objects;

/** Trusted execution boundary, independent of the scope of reusable metadata definitions. */
public enum ExecutionScope {
    APP,
    PLATFORM;

    public void validate(Long tenantId, Long sourceAppId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
        if (this == APP) {
            Objects.requireNonNull(sourceAppId, "sourceAppId must not be null for APP execution");
            if (sourceAppId <= 0) {
                throw new IllegalArgumentException("sourceAppId must be positive for APP execution");
            }
        } else if (sourceAppId != null || !TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(tenantId)) {
            throw new IllegalArgumentException("PLATFORM execution requires the platform tenant and no sourceAppId");
        }
    }
}
