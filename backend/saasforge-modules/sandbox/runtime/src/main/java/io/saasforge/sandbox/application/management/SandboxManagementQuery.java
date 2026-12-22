package io.saasforge.sandbox.application.management;

import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;

public record SandboxManagementQuery(
        SandboxRuntimeScope scope,
        SandboxInstanceStatus status,
        String providerCode,
        String ownerType,
        String ownerRef,
        Instant createdBefore,
        Long idBefore,
        int limit
) {

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    public SandboxManagementQuery {
        Objects.requireNonNull(scope, "scope must not be null");
        providerCode = optionalText(providerCode);
        ownerType = optionalText(ownerType);
        ownerRef = optionalText(ownerRef);
        if ((createdBefore == null) != (idBefore == null)) {
            throw new IllegalArgumentException("createdBefore and idBefore must be supplied together");
        }
        if (idBefore != null && idBefore <= 0) {
            throw new IllegalArgumentException("idBefore must be positive");
        }
        if (limit <= 0 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
    }

    public SandboxManagementQuery withCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return this;
        }
        int separator = cursor.lastIndexOf(':');
        if (separator <= 0 || separator == cursor.length() - 1) {
            throw new IllegalArgumentException("cursor is invalid");
        }
        try {
            return new SandboxManagementQuery(
                    scope,
                    status,
                    providerCode,
                    ownerType,
                    ownerRef,
                    Instant.parse(cursor.substring(0, separator)),
                    Long.parseLong(cursor.substring(separator + 1)),
                    limit);
        } catch (DateTimeParseException | NumberFormatException exception) {
            throw new IllegalArgumentException("cursor is invalid", exception);
        }
    }

    static String cursor(Instant createdAt, Long id) {
        return createdAt + ":" + id;
    }

    private static String optionalText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value;
    }
}
