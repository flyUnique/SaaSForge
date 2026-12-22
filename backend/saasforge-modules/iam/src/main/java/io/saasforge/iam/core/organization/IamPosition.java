package io.saasforge.iam.core.organization;

import java.time.Instant;
import java.util.Objects;

public record IamPosition(
        Long tenantId,
        Long positionId,
        String positionCode,
        String positionName,
        Long orgId,
        IamOrgStatus status,
        String description,
        Instant createdAt,
        Instant updatedAt
) {
    public IamPosition {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(positionId, "positionId must not be null");
        if (positionCode == null || positionCode.isBlank()) {
            throw new IllegalArgumentException("positionCode must not be blank");
        }
        if (positionName == null || positionName.isBlank()) {
            throw new IllegalArgumentException("positionName must not be blank");
        }
        Objects.requireNonNull(orgId, "orgId must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }

    public IamPosition withOrgId(Long orgId, Instant updatedAt) {
        return new IamPosition(
                tenantId,
                positionId,
                positionCode,
                positionName,
                Objects.requireNonNull(orgId, "orgId must not be null"),
                status,
                description,
                createdAt,
                Objects.requireNonNull(updatedAt, "updatedAt must not be null")
        );
    }
}
