package io.saasforge.iam.core.access;

import io.saasforge.metadata.MetadataScope;


import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Objects;

public record IamPermission(
        Long tenantId,
        Long appId,
        MetadataScope metadataScope,
        Long permissionId,
        String permissionCode,
        String permissionName,
        IamPermissionType permissionType,
        String resourceCode,
        String actionCode,
        IamPermissionStatus status,
        boolean apiKeyEnabled,
        IamApiKeyPermissionRiskLevel apiKeyRiskLevel,
        String description,
        Instant createdAt,
        Instant updatedAt,
        MetadataMaintenanceActor createdBy,
        MetadataMaintenanceActor updatedBy,
        long versionNo
) {
    public IamPermission {
        new io.saasforge.metadata.MetadataOwner(metadataScope, appId, tenantId);
        Objects.requireNonNull(permissionId, "permissionId must not be null");
        requireText(permissionCode, "permissionCode must not be blank");
        requireText(permissionName, "permissionName must not be blank");
        Objects.requireNonNull(permissionType, "permissionType must not be null");
        requireText(resourceCode, "resourceCode must not be blank");
        requireText(actionCode, "actionCode must not be blank");
        IamPermissionDefinition.requireValid(permissionCode, permissionType, resourceCode, actionCode, apiKeyEnabled);
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(apiKeyRiskLevel, "apiKeyRiskLevel must not be null");
        if (!apiKeyEnabled && apiKeyRiskLevel != IamApiKeyPermissionRiskLevel.FORBIDDEN) {
            throw new IllegalArgumentException("apiKeyRiskLevel must be FORBIDDEN when apiKeyEnabled is false");
        }
        if (apiKeyEnabled && apiKeyRiskLevel == IamApiKeyPermissionRiskLevel.FORBIDDEN) {
            throw new IllegalArgumentException("apiKeyRiskLevel must not be FORBIDDEN when apiKeyEnabled is true");
        }
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        Objects.requireNonNull(createdBy, "createdBy must not be null");
        Objects.requireNonNull(updatedBy, "updatedBy must not be null");
        if (updatedAt.isBefore(createdAt) || versionNo < 0) {
            throw new IllegalArgumentException("permission audit chronology or row version is invalid");
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
