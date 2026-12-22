package io.saasforge.iam.core.initialization;

import java.util.Objects;

public record IamTenantAppInitializationRoleDefinition(
        String roleCode,
        String roleName,
        String userType,
        String description
) {
    public IamTenantAppInitializationRoleDefinition {
        roleCode = requireText(roleCode, "roleCode must not be blank");
        roleName = requireText(roleName, "roleName must not be blank");
        userType = requireText(userType, "userType must not be blank");
    }

    static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    static String normalizeNullable(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
