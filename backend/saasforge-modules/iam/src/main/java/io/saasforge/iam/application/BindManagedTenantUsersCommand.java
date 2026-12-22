package io.saasforge.iam.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

public record BindManagedTenantUsersCommand(
        Long tenantId,
        List<Long> userIds,
        boolean grantSuperAdmin
) {
    public BindManagedTenantUsersCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        userIds = List.copyOf(new LinkedHashSet<>(Objects.requireNonNull(userIds, "userIds must not be null")));
    }

    public BindManagedTenantUsersCommand(Long tenantId, List<Long> userIds) {
        this(tenantId, userIds, false);
    }
}
