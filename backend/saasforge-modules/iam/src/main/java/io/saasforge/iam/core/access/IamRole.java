package io.saasforge.iam.core.access;

import io.saasforge.iam.core.user.IamUserType;

import java.time.Instant;
import java.util.Objects;

public record IamRole(
        Long tenantId,
        Long roleId,
        String roleCode,
        String roleName,
        IamUserType userType,
        IamRoleStatus status,
        String description,
        Instant createdAt,
        Instant updatedAt
) {
    public IamRole {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        requireText(roleCode, "roleCode must not be blank");
        requireText(roleName, "roleName must not be blank");
        Objects.requireNonNull(userType, "userType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
