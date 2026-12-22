package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;

import java.util.Objects;

public record SandboxProviderResourceAttempt(
        SandboxProviderResourceAttemptKind kind,
        Long operationId,
        SandboxOperationType operationType,
        String canonicalRequestDigest
) {

    public SandboxProviderResourceAttempt {
        Objects.requireNonNull(kind, "kind must not be null");
        operationId = requirePositive(operationId, "operationId");
        Objects.requireNonNull(operationType, "operationType must not be null");
        canonicalRequestDigest = requireDigest(canonicalRequestDigest, "canonicalRequestDigest");
        if (kind == SandboxProviderResourceAttemptKind.INITIAL_CREATE
                && operationType != SandboxOperationType.SANDBOX_CREATE) {
            throw new IllegalArgumentException("INITIAL_CREATE attempt must use SANDBOX_CREATE");
        }
        if (kind == SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT
                && operationType != SandboxOperationType.SNAPSHOT_RESTORE) {
            throw new IllegalArgumentException("SNAPSHOT_REPLACEMENT attempt must use SNAPSHOT_RESTORE");
        }
        if (kind == SandboxProviderResourceAttemptKind.SESSION_REPLACEMENT
                && operationType != SandboxOperationType.SANDBOX_RENEW) {
            throw new IllegalArgumentException("SESSION_REPLACEMENT attempt must use SANDBOX_RENEW");
        }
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
