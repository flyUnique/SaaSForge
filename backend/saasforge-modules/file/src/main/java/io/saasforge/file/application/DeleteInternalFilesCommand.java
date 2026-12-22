package io.saasforge.file.application;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public record DeleteInternalFilesCommand(
        Long tenantId,
        String bizType,
        String bizId,
        Set<String> bizRoles,
        String reason
) {
    public DeleteInternalFilesCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        LinkedHashSet<String> roles = new LinkedHashSet<>(Objects.requireNonNull(bizRoles, "bizRoles must not be null"));
        if (roles.isEmpty() || roles.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException("bizRoles must not be empty or blank");
        }
        bizRoles = Set.copyOf(roles);
        requireText(reason, "reason must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
