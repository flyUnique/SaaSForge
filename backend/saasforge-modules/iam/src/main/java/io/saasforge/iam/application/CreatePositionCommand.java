package io.saasforge.iam.application;

import java.util.Objects;

public record CreatePositionCommand(
        Long tenantId,
        Long orgId,
        String positionCode,
        String positionName,
        String description
) {
    public CreatePositionCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(orgId, "orgId must not be null");
        requireText(positionCode, "positionCode must not be blank");
        requireText(positionName, "positionName must not be blank");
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
