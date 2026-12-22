package io.saasforge.iam.application;

import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgType;

import java.time.Instant;
import java.util.Objects;

public record IamOrganizationUnitView(
        Long tenantId,
        Long orgId,
        Long parentId,
        String orgCode,
        String orgName,
        IamOrgType orgType,
        String path,
        int level,
        int sortNo,
        IamOrganizationLeaderView leader,
        IamOrgStatus status,
        Instant createdAt,
        Instant updatedAt
) {

    public IamOrganizationUnitView {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(orgId, "orgId must not be null");
        Objects.requireNonNull(orgType, "orgType must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }
}
