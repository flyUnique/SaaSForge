package io.saasforge.iam.application;

import java.util.Objects;

public record UnbindManagedTenantUserCommand(
        Long tenantId,
        Long userId
) {
    public UnbindManagedTenantUserCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
    }
}
