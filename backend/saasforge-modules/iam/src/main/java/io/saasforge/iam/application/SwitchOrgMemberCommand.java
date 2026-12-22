package io.saasforge.iam.application;

import java.util.Objects;

public record SwitchOrgMemberCommand(
        Long tenantId,
        Long userId,
        Long sourceOrgId,
        Long targetOrgId,
        Long targetPositionId
) {

    public SwitchOrgMemberCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(targetOrgId, "targetOrgId must not be null");
        if (sourceOrgId != null && sourceOrgId.equals(targetOrgId)) {
            throw new IllegalArgumentException("sourceOrgId and targetOrgId must differ");
        }
    }
}
