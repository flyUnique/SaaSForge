package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.ManagedFunctionSessionState;

import java.time.Duration;
import java.time.Instant;

public record ManagedFunctionSessionView(
        String providerSessionId,
        ManagedFunctionSessionState state,
        Instant createdAt,
        Instant updatedAt,
        Instant expiresAt,
        Duration idleTimeout,
        String physicalInstanceId,
        String providerRequestId
) {

    public ManagedFunctionSessionView {
        if (providerSessionId == null || providerSessionId.isBlank()) {
            throw new IllegalArgumentException("providerSessionId is required");
        }
        if (state == null) {
            throw new IllegalArgumentException("state is required");
        }
        if (idleTimeout != null && (idleTimeout.isZero() || idleTimeout.isNegative())) {
            throw new IllegalArgumentException("idleTimeout must be positive");
        }
        physicalInstanceId = optional(physicalInstanceId);
        providerRequestId = optional(providerRequestId);
    }

    private static String optional(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    @Override
    public String toString() {
        return "ManagedFunctionSessionView[providerSessionId=[REDACTED], state=" + state
                + ", createdAt=" + createdAt + ", updatedAt=" + updatedAt + ", expiresAt=" + expiresAt
                + ", idleTimeout=" + idleTimeout
                + ", physicalInstanceId=" + (physicalInstanceId == null ? "absent" : "[REDACTED]")
                + ", providerRequestId=" + (providerRequestId == null ? "absent" : "[REDACTED]") + "]";
    }
}
