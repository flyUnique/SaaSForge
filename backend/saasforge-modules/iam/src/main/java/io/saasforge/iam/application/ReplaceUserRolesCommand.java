package io.saasforge.iam.application;

import java.util.List;
import java.util.Objects;

public record ReplaceUserRolesCommand(
        Long tenantId,
        Long userId,
        List<Long> roleIds
) {
    public ReplaceUserRolesCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        roleIds = List.copyOf(Objects.requireNonNull(roleIds, "roleIds must not be null"));
        roleIds.forEach(roleId -> Objects.requireNonNull(roleId, "roleId must not be null"));
    }
}
