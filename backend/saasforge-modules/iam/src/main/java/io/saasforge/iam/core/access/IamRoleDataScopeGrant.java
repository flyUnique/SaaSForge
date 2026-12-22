package io.saasforge.iam.core.access;

import java.time.Instant;
import java.util.Objects;

public record IamRoleDataScopeGrant(
        Long tenantId,
        Long grantId,
        Long roleId,
        Long dataScopeId,
        Instant createdAt
) {
    public IamRoleDataScopeGrant {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(grantId, "grantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        Objects.requireNonNull(dataScopeId, "dataScopeId must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }
}
