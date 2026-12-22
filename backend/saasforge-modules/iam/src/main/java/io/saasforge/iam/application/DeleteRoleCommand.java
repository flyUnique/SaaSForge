package io.saasforge.iam.application;

import java.util.Objects;

public record DeleteRoleCommand(Long tenantId, Long roleId) {
    public DeleteRoleCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
    }
}
