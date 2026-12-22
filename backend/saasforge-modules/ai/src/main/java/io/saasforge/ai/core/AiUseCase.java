package io.saasforge.ai.core;

import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

public record AiUseCase(
        Long id,
        Long appId,
        Long tenantId,
        String useCaseCode,
        AiExecutionMode executionMode,
        boolean allowRawInput,
        String requiredSensitivePermission,
        String modelProfileCode,
        int activeTemplateVersion,
        boolean enabled,
        Long createdBy,
        Long updatedBy,
        Instant createdAt,
        Instant updatedAt,
        Long versionNo
) {

    public AiUseCase {
        Objects.requireNonNull(id, "id must not be null");
        if (id <= 0) throw new IllegalArgumentException("id must be positive");
        Objects.requireNonNull(appId, "appId must not be null");
        if (appId <= 0 || (tenantId != null && tenantId <= 0)) {
            throw new IllegalArgumentException("App and tenant IDs must be positive");
        }
        useCaseCode = requireText(useCaseCode, "useCaseCode");
        Objects.requireNonNull(executionMode, "executionMode must not be null");
        requiredSensitivePermission = normalize(requiredSensitivePermission);
        if (allowRawInput && requiredSensitivePermission == null) {
            throw new IllegalArgumentException("requiredSensitivePermission must not be blank when raw input is allowed");
        }
        modelProfileCode = requireText(modelProfileCode, "modelProfileCode");
        if (activeTemplateVersion < 1) {
            throw new IllegalArgumentException("activeTemplateVersion must be at least 1");
        }
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(createdBy, "createdBy must not be null");
        Objects.requireNonNull(updatedBy, "updatedBy must not be null");
        if (createdBy <= 0 || updatedBy <= 0) {
            throw new IllegalArgumentException("Configuration actors must be positive SYS_USER IDs");
        }
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    public boolean allowsRawInput(SecurityContext context) {
        return allowRawInput && Objects.requireNonNull(context, "context must not be null")
                .hasPermission(requiredSensitivePermission);
    }

    private static String requireText(String value, String fieldName) {
        String normalized = normalize(value);
        if (normalized == null) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return normalized;
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }
}
