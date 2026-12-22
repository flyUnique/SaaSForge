package io.saasforge.iam.core.initialization;

import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;

public record PublishTenantAppInitializationVersionCommand(
        SecurityContext context,
        Long templateId,
        String description,
        List<IamTenantAppInitializationRoleDefinition> roles,
        List<IamTenantAppInitializationDataScopeDefinition> dataScopes,
        List<IamTenantAppInitializationRolePermissionGrantDefinition> rolePermissionGrants,
        List<IamTenantAppInitializationRoleDataScopeGrantDefinition> roleDataScopeGrants
) {
    public PublishTenantAppInitializationVersionCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(templateId, "templateId must not be null");
        roles = List.copyOf(Objects.requireNonNull(roles, "roles must not be null"));
        dataScopes = List.copyOf(Objects.requireNonNull(dataScopes, "dataScopes must not be null"));
        rolePermissionGrants = List.copyOf(Objects.requireNonNull(
                rolePermissionGrants,
                "rolePermissionGrants must not be null"
        ));
        roleDataScopeGrants = List.copyOf(Objects.requireNonNull(
                roleDataScopeGrants,
                "roleDataScopeGrants must not be null"
        ));
    }
}
