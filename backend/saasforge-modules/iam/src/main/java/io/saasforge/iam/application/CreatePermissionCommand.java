package io.saasforge.iam.application;


import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.access.IamPermissionDefinition;
import io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel;

import java.util.Objects;

public record CreatePermissionCommand(
        Long tenantId,
        Long appId,
        io.saasforge.metadata.MetadataScope metadataScope,
        String permissionCode,
        String permissionName,
        IamPermissionType permissionType,
        String resourceCode,
        String actionCode,
        boolean apiKeyEnabled,
        IamApiKeyPermissionRiskLevel apiKeyRiskLevel,
        String description
) {
    public CreatePermissionCommand {
        new io.saasforge.metadata.MetadataOwner(metadataScope, appId, tenantId);
        requireText(permissionCode, "permissionCode must not be blank");
        requireText(permissionName, "permissionName must not be blank");
        Objects.requireNonNull(permissionType, "permissionType must not be null");
        requireText(resourceCode, "resourceCode must not be blank");
        requireText(actionCode, "actionCode must not be blank");
        IamPermissionDefinition.requireValid(permissionCode, permissionType, resourceCode, actionCode, apiKeyEnabled);
        if (apiKeyRiskLevel == null) {
            apiKeyRiskLevel = apiKeyEnabled ? IamApiKeyPermissionRiskLevel.LOW : IamApiKeyPermissionRiskLevel.FORBIDDEN;
        }
        if (!apiKeyEnabled && apiKeyRiskLevel != IamApiKeyPermissionRiskLevel.FORBIDDEN) {
            throw new IllegalArgumentException("apiKeyRiskLevel must be FORBIDDEN when apiKeyEnabled is false");
        }
        if (apiKeyEnabled && apiKeyRiskLevel == IamApiKeyPermissionRiskLevel.FORBIDDEN) {
            throw new IllegalArgumentException("apiKeyRiskLevel must not be FORBIDDEN when apiKeyEnabled is true");
        }
        description = trimToNull(description);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
