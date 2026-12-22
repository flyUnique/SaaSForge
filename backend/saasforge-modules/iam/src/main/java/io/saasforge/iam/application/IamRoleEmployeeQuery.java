package io.saasforge.iam.application;

import java.util.Objects;

public record IamRoleEmployeeQuery(
        Long tenantId,
        Long roleId,
        int pageNo,
        int pageSize
) {

    public IamRoleEmployeeQuery {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        new IamEmployeeOrganizationQuery(tenantId, null, roleId, pageNo, pageSize);
    }
}
