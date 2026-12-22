package io.saasforge.iam.application;

import java.util.Objects;

public record SetPrimaryOrgMemberCommand(
        Long tenantId,
        Long userId,
        Long orgId
) {
    public SetPrimaryOrgMemberCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(orgId, "orgId must not be null");
    }
}
