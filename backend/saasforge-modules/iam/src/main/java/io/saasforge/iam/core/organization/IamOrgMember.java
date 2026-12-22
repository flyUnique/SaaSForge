package io.saasforge.iam.core.organization;

import java.time.Instant;
import java.util.Objects;

public record IamOrgMember(
        Long tenantId,
        Long memberId,
        Long orgId,
        Long userId,
        Long positionId,
        boolean primaryMember,
        boolean leader,
        IamOrgMemberStatus status,
        Instant effectiveFrom,
        Instant effectiveTo,
        Instant createdAt,
        Instant updatedAt
) {
    public IamOrgMember {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(memberId, "memberId must not be null");
        Objects.requireNonNull(orgId, "orgId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }

    public IamOrgMember withStatus(IamOrgMemberStatus status, Instant updatedAt) {
        return new IamOrgMember(
                tenantId,
                memberId,
                orgId,
                userId,
                positionId,
                primaryMember,
                leader,
                Objects.requireNonNull(status, "status must not be null"),
                effectiveFrom,
                effectiveTo,
                createdAt,
                Objects.requireNonNull(updatedAt, "updatedAt must not be null")
        );
    }

    public IamOrgMember withPrimaryMember(boolean primaryMember, Instant updatedAt) {
        return new IamOrgMember(
                tenantId,
                memberId,
                orgId,
                userId,
                positionId,
                primaryMember,
                leader,
                status,
                effectiveFrom,
                effectiveTo,
                createdAt,
                Objects.requireNonNull(updatedAt, "updatedAt must not be null")
        );
    }
}
