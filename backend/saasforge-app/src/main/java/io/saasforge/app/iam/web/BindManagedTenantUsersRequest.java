package io.saasforge.app.iam.web;

import java.util.List;

public record BindManagedTenantUsersRequest(List<Long> userIds, Boolean grantSuperAdmin) {
    public BindManagedTenantUsersRequest {
        userIds = List.copyOf(userIds == null ? List.of() : userIds);
    }

    public boolean shouldGrantSuperAdmin() {
        return Boolean.TRUE.equals(grantSuperAdmin);
    }
}
