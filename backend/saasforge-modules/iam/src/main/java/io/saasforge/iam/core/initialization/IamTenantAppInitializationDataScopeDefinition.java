package io.saasforge.iam.core.initialization;

import io.saasforge.security.DataScopeType;

import java.util.Objects;

public record IamTenantAppInitializationDataScopeDefinition(
        String resourceCode,
        DataScopeType scopeType,
        String bindingType,
        String bindingId,
        String description
) {
    public IamTenantAppInitializationDataScopeDefinition {
        resourceCode = IamTenantAppInitializationRoleDefinition.requireText(resourceCode, "resourceCode must not be blank");
        Objects.requireNonNull(scopeType, "scopeType must not be null");
        bindingType = IamTenantAppInitializationRoleDefinition.normalizeNullable(bindingType);
        bindingId = IamTenantAppInitializationRoleDefinition.normalizeNullable(bindingId);
    }
}
