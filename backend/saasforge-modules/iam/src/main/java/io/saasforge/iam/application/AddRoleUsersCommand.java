package io.saasforge.iam.application;

import java.util.List;
import java.util.Objects;

public record AddRoleUsersCommand(Long tenantId, Long roleId, List<Long> userIds) {
    public AddRoleUsersCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        userIds = List.copyOf(Objects.requireNonNull(userIds, "userIds must not be null"));
    }
}
