package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel;
import io.saasforge.iam.core.access.IamPermissionType;

import java.util.Objects;

public record UpdatePermissionCommand(
        Long tenantId,
        Long appId,
        Long permissionId,
        String permissionCode,
        String permissionName,
        IamPermissionType permissionType,
        String resourceCode,
        String actionCode,
        Boolean apiKeyEnabled,
        IamApiKeyPermissionRiskLevel apiKeyRiskLevel,
        String description
) {
    public UpdatePermissionCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(permissionId, "permissionId must not be null");
        permissionCode = optionalText(permissionCode, "permissionCode must not be blank");
        permissionName = optionalText(permissionName, "permissionName must not be blank");
        resourceCode = optionalText(resourceCode, "resourceCode must not be blank");
        actionCode = optionalText(actionCode, "actionCode must not be blank");
        if (apiKeyEnabled != null && !apiKeyEnabled && apiKeyRiskLevel != null
                && apiKeyRiskLevel != IamApiKeyPermissionRiskLevel.FORBIDDEN) {
            throw new IllegalArgumentException("apiKeyRiskLevel must be FORBIDDEN when apiKeyEnabled is false");
        }
        if (Boolean.TRUE.equals(apiKeyEnabled) && apiKeyRiskLevel == IamApiKeyPermissionRiskLevel.FORBIDDEN) {
            throw new IllegalArgumentException("apiKeyRiskLevel must not be FORBIDDEN when apiKeyEnabled is true");
        }
        description = trimToNull(description);
    }

    private static String optionalText(String value, String message) {
        if (value == null) {
            return null;
        }
        if (value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
