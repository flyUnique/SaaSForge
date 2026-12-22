package io.saasforge.iam.core.access;

import java.time.Instant;
import java.util.Objects;

public record IamUserRoleGrant(
        Long tenantId,
        Long grantId,
        Long userId,
        Long roleId,
        Instant createdAt
) {
    public IamUserRoleGrant {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(grantId, "grantId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }
}
