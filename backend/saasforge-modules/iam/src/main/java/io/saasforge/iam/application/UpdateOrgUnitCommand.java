package io.saasforge.iam.application;

import io.saasforge.iam.core.organization.IamOrgType;

import java.util.Objects;

public record UpdateOrgUnitCommand(
        Long tenantId,
        Long orgId,
        String orgName,
        IamOrgType orgType,
        Long leaderUserId
) {
    public UpdateOrgUnitCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(orgId, "orgId must not be null");
        requireText(orgName, "orgName must not be blank");
        Objects.requireNonNull(orgType, "orgType must not be null");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
