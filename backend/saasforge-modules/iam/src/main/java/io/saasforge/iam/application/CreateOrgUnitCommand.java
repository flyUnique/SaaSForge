package io.saasforge.iam.application;

import io.saasforge.iam.core.organization.IamOrgType;

import java.util.Objects;

public record CreateOrgUnitCommand(
        Long tenantId,
        Long parentId,
        String orgName,
        IamOrgType orgType,
        Long leaderUserId
) {
    public CreateOrgUnitCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        requireText(orgName, "orgName must not be blank");
        orgType = orgType == null ? IamOrgType.DEPARTMENT : orgType;
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

}
