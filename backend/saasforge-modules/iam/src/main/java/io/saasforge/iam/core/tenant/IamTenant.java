package io.saasforge.iam.core.tenant;

import io.saasforge.security.TenantContext;

import java.time.Instant;
import java.util.Objects;

public record IamTenant(
        Long tenantId,
        String tenantCode,
        String tenantName,
        IamTenantType tenantType,
        IamTenantStatus status,
        IamTenantIsolationMode isolationMode,
        Instant createdAt,
        Instant updatedAt
) {
    public IamTenant {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (tenantCode == null || tenantCode.isBlank()) {
            throw new IllegalArgumentException("tenantCode must not be blank");
        }
        if (tenantName == null || tenantName.isBlank()) {
            throw new IllegalArgumentException("tenantName must not be blank");
        }
        Objects.requireNonNull(tenantType, "tenantType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(isolationMode, "isolationMode must not be null");
    }

    public TenantContext toTenantContext(long tenantVersion) {
        return new TenantContext(tenantId, tenantCode, tenantType.name(), tenantName, tenantVersion);
    }

    public IamTenant withStatus(IamTenantStatus status) {
        return new IamTenant(
                tenantId,
                tenantCode,
                tenantName,
                tenantType,
                Objects.requireNonNull(status, "status must not be null"),
                isolationMode,
                createdAt,
                updatedAt
        );
    }

    public IamTenant withProfile(
            String tenantName,
            IamTenantType tenantType,
            IamTenantStatus status,
            Instant updatedAt
    ) {
        return new IamTenant(
                tenantId, tenantCode, tenantName, tenantType, status, isolationMode, createdAt, updatedAt
        );
    }
}
