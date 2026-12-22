package io.saasforge.iam.core.initialization;

public record IamTenantAppInitializationRolePermissionGrantDefinition(
        String roleCode,
        String permissionCode
) {
    public IamTenantAppInitializationRolePermissionGrantDefinition {
        roleCode = IamTenantAppInitializationRoleDefinition.requireText(roleCode, "roleCode must not be blank");
        permissionCode = IamTenantAppInitializationRoleDefinition.requireText(
                permissionCode,
                "permissionCode must not be blank"
        );
    }
}
