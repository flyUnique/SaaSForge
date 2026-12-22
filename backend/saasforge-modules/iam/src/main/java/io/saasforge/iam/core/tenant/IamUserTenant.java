package io.saasforge.iam.core.tenant;

import java.time.Instant;
import java.util.Objects;

public record IamUserTenant(
        Long membershipId,
        Long userId,
        Long tenantId,
        IamUserTenantStatus status,
        Instant createdAt,
        Instant updatedAt
) {
    public boolean active() {
        return status == IamUserTenantStatus.ACTIVE;
    }

    public IamUserTenant withStatus(IamUserTenantStatus status, Instant updatedAt) {
        return new IamUserTenant(
                membershipId,
                userId,
                tenantId,
                Objects.requireNonNull(status, "status must not be null"),
                createdAt,
                Objects.requireNonNull(updatedAt, "updatedAt must not be null")
        );
    }
}
