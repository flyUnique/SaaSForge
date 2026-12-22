package io.saasforge.iam.application;

import java.util.Objects;

public record AssignOrgMemberCommand(
        Long tenantId,
        Long orgId,
        Long userId,
        Long positionId,
        boolean primaryMember,
        boolean leader
) {
    public AssignOrgMemberCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(orgId, "orgId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
    }
}
