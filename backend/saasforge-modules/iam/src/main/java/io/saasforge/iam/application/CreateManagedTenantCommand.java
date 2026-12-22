package io.saasforge.iam.application;

import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

public record CreateManagedTenantCommand(
        Long operatorUserId,
        String tenantCode,
        String tenantName,
        IamTenantType tenantType,
        IamTenantStatus status,
        List<Long> appIds
) {
    public CreateManagedTenantCommand {
        Objects.requireNonNull(operatorUserId, "operatorUserId must not be null");
        tenantCode = requireText(tenantCode, "tenantCode must not be blank");
        tenantName = requireText(tenantName, "tenantName must not be blank");
        Objects.requireNonNull(tenantType, "tenantType must not be null");
        if (tenantType == IamTenantType.ADMIN) {
            throw IamTenantManagementException.invalidType();
        }
        status = status == null ? IamTenantStatus.ACTIVE : status;
        appIds = List.copyOf(new LinkedHashSet<>(Objects.requireNonNull(appIds, "appIds must not be null")));
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }
}
