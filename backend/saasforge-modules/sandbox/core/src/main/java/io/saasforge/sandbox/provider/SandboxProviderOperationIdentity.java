package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;

import java.util.Objects;

public record SandboxProviderOperationIdentity(
        Long operationId,
        SandboxOperationType operationType,
        Long sandboxId,
        String idempotencyKey,
        String canonicalRequestDigest
) {

    public SandboxProviderOperationIdentity {
        operationId = requirePositive(operationId, "operationId");
        Objects.requireNonNull(operationType, "operationType must not be null");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be blank");
        }
        canonicalRequestDigest = requireDigest(canonicalRequestDigest, "canonicalRequestDigest");
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String requireDigest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }
}
