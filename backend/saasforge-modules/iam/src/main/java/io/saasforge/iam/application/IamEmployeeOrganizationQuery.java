package io.saasforge.iam.application;

import java.util.Objects;

public record IamEmployeeOrganizationQuery(
        Long tenantId,
        Long orgId,
        Long roleId,
        int pageNo,
        int pageSize
) {

    public static final int MAX_PAGE_SIZE = 100;

    public IamEmployeeOrganizationQuery {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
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
