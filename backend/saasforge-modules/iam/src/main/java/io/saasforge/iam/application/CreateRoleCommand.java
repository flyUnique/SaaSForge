package io.saasforge.iam.application;

import io.saasforge.iam.core.user.IamUserType;

import java.util.Objects;

public record CreateRoleCommand(
        Long tenantId,
        String roleCode,
        String roleName,
        IamUserType userType,
        String description
) {
    public CreateRoleCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        requireText(roleCode, "roleCode must not be blank");
        requireText(roleName, "roleName must not be blank");
        Objects.requireNonNull(userType, "userType must not be null");
        description = trimToNull(description);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
