package io.saasforge.app.iam.web;

import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;

import java.util.List;

public record CreateManagedTenantRequest(
        String tenantCode,
        String tenantName,
        IamTenantType tenantType,
        IamTenantStatus status,
        List<Long> appIds
) {
    public CreateManagedTenantRequest {
        appIds = List.copyOf(appIds == null ? List.of() : appIds);
    }
}
