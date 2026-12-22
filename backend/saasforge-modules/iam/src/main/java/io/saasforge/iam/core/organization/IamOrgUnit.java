package io.saasforge.iam.core.organization;

import java.time.Instant;
import java.util.Objects;

public record IamOrgUnit(
        Long tenantId,
        Long orgId,
        Long parentId,
        String orgCode,
        String orgName,
        IamOrgType orgType,
        String path,
        int level,
        int sortNo,
        Long leaderUserId,
        IamOrgStatus status,
        Instant createdAt,
        Instant updatedAt
) {
    public IamOrgUnit {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(orgId, "orgId must not be null");
        if (orgCode == null || orgCode.isBlank()) {
            throw new IllegalArgumentException("orgCode must not be blank");
        }
        if (orgName == null || orgName.isBlank()) {
            throw new IllegalArgumentException("orgName must not be blank");
        }
        Objects.requireNonNull(orgType, "orgType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        if (level < 0) {
            throw new IllegalArgumentException("level must not be negative");
        }
        if (sortNo < 0) {
            throw new IllegalArgumentException("sortNo must not be negative");
        }
    }

    public IamOrgUnit withParent(Long parentId, String path, int level, Instant updatedAt) {
        return new IamOrgUnit(
                tenantId,
                orgId,
                parentId,
                orgCode,
                orgName,
                orgType,
                path,
                level,
                sortNo,
                leaderUserId,
                status,
                createdAt,
                Objects.requireNonNull(updatedAt, "updatedAt must not be null")
        );
    }

    public IamOrgUnit withProfile(String orgName, IamOrgType orgType, Long leaderUserId, Instant updatedAt) {
        return new IamOrgUnit(
                tenantId,
                orgId,
                parentId,
                orgCode,
                orgName,
                orgType,
                path,
                level,
                sortNo,
                leaderUserId,
                status,
                createdAt,
                Objects.requireNonNull(updatedAt, "updatedAt must not be null")
        );
    }
}
