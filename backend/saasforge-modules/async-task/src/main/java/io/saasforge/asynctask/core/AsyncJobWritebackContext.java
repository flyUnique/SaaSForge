package io.saasforge.asynctask.core;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public record AsyncJobWritebackContext(
        Long tenantId,
        Long sourceAppId,
        Long jobId,
        int attempt,
        String invocationCode,
        Set<AsyncJobWritebackOperation> allowedOperations,
        Instant issuedAt,
        Instant expiresAt,
        String keyId
) {

    public AsyncJobWritebackContext {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(jobId, "jobId must not be null");
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be at least 1");
        }
        invocationCode = requireText(invocationCode, "invocationCode");
        allowedOperations = Set.copyOf(Objects.requireNonNull(
                allowedOperations,
                "allowedOperations must not be null"
        ));
        if (allowedOperations.isEmpty()) {
            throw new IllegalArgumentException("allowedOperations must not be empty");
        }
        Objects.requireNonNull(issuedAt, "issuedAt must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        if (!expiresAt.isAfter(issuedAt)) {
            throw new IllegalArgumentException("expiresAt must be after issuedAt");
        }
        keyId = requireText(keyId, "keyId");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
