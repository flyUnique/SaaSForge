package io.saasforge.iam.application;

import java.util.Objects;

public record RemoveRoleUserCommand(Long tenantId, Long roleId, Long userId) {
    public RemoveRoleUserCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
    }
}
