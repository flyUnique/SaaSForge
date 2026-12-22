package io.saasforge.iam.application;

import io.saasforge.iam.core.user.IamUserType;

import java.util.Objects;

public record IamRoleUserQuery(
        Long tenantId,
        Long roleId,
        IamUserType userType,
        boolean assignedOnly,
        String keyword,
        int pageNo,
        int pageSize
) {
    public static final int MAX_PAGE_SIZE = 100;

    public IamRoleUserQuery {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        Objects.requireNonNull(userType, "userType must not be null");
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be greater than or equal to 1");
        }
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("pageSize must be between 1 and " + MAX_PAGE_SIZE);
        }
    }

    public long offset() {
        return (long) (pageNo - 1) * pageSize;
    }
}
