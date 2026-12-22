package io.saasforge.iam.application;

import java.util.List;
import java.util.Objects;

public record ReplaceRolePermissionsCommand(
        Long tenantId,
        Long appId,
        Long roleId,
        List<Long> permissionIds
) {
    public ReplaceRolePermissionsCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        permissionIds = List.copyOf(Objects.requireNonNull(permissionIds, "permissionIds must not be null"));
        permissionIds.forEach(permissionId -> Objects.requireNonNull(permissionId, "permissionId must not be null"));
    }
}
