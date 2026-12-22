package io.saasforge.iam.application;

import java.util.Objects;

public record DeleteOrgUnitCommand(
        Long tenantId,
        Long orgId,
        Long targetOrgId
) {

    public DeleteOrgUnitCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(orgId, "orgId must not be null");
        Objects.requireNonNull(targetOrgId, "targetOrgId must not be null");
        if (orgId.equals(targetOrgId)) {
            throw new IllegalArgumentException("orgId and targetOrgId must differ");
        }
    }
}
