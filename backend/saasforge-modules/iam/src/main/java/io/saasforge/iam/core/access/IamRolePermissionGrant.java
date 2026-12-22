package io.saasforge.iam.core.access;

import java.time.Instant;
import java.util.Objects;

public record IamRolePermissionGrant(
        Long tenantId,
        Long grantId,
        Long roleId,
        Long permissionId,
        Instant createdAt
) {
    public IamRolePermissionGrant {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(grantId, "grantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        Objects.requireNonNull(permissionId, "permissionId must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }
}
