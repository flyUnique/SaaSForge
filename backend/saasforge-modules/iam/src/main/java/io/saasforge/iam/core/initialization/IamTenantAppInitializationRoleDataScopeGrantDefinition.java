package io.saasforge.iam.core.initialization;

import io.saasforge.security.DataScopeType;

import java.util.Objects;

public record IamTenantAppInitializationRoleDataScopeGrantDefinition(
        String roleCode,
        String resourceCode,
        DataScopeType scopeType,
        String bindingType,
        String bindingId
) {
    public IamTenantAppInitializationRoleDataScopeGrantDefinition {
        roleCode = IamTenantAppInitializationRoleDefinition.requireText(roleCode, "roleCode must not be blank");
        resourceCode = IamTenantAppInitializationRoleDefinition.requireText(resourceCode, "resourceCode must not be blank");
        Objects.requireNonNull(scopeType, "scopeType must not be null");
        bindingType = IamTenantAppInitializationRoleDefinition.normalizeNullable(bindingType);
        bindingId = IamTenantAppInitializationRoleDefinition.normalizeNullable(bindingId);
    }
}
