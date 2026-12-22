package io.saasforge.iam.application;

import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record IamManagedTenantView(
        Long tenantId,
        String tenantCode,
        String tenantName,
        IamTenantType tenantType,
        IamTenantStatus status,
        IamTenantIsolationMode isolationMode,
        boolean builtin,
        List<IamManagedTenantAppView> apps,
        Instant createdAt,
        Instant updatedAt
) {
    public IamManagedTenantView {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(tenantCode, "tenantCode must not be null");
        Objects.requireNonNull(tenantName, "tenantName must not be null");
        Objects.requireNonNull(tenantType, "tenantType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(isolationMode, "isolationMode must not be null");
        apps = List.copyOf(Objects.requireNonNull(apps, "apps must not be null"));
    }
}
