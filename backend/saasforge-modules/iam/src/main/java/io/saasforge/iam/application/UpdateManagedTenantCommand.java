package io.saasforge.iam.application;

import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

public record UpdateManagedTenantCommand(
        Long tenantId,
        String tenantName,
        IamTenantType tenantType,
        IamTenantStatus status,
        List<Long> appIds
) {
    public UpdateManagedTenantCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        tenantName = requireText(tenantName, "tenantName must not be blank");
        Objects.requireNonNull(tenantType, "tenantType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        appIds = List.copyOf(new LinkedHashSet<>(Objects.requireNonNull(appIds, "appIds must not be null")));
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }
}
