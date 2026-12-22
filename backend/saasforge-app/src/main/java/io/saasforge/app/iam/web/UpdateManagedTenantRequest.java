package io.saasforge.app.iam.web;

import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;

import java.util.List;
import java.util.Objects;

public record UpdateManagedTenantRequest(
        String tenantName,
        IamTenantType tenantType,
        IamTenantStatus status,
        List<Long> appIds
) {
    public UpdateManagedTenantRequest {
        appIds = List.copyOf(Objects.requireNonNull(appIds, "appIds must not be null"));
    }
}
