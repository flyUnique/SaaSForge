package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public record SandboxOperationView(
        Long operationId,
        Long sandboxId,
        SandboxOperationType operationType,
        SandboxOperationStatus status,
        String idempotencyKey,
        String requestDigest,
        Optional<SandboxError> error,
        Instant createdAt,
        Instant updatedAt,
        long versionNo,
        Optional<SandboxOperationOrigin> origin
) {

    public SandboxOperationView(Long operationId, Long sandboxId, SandboxOperationType operationType,
            SandboxOperationStatus status, String idempotencyKey, String requestDigest,
            Optional<SandboxError> error, Instant createdAt, Instant updatedAt, long versionNo) {
        this(operationId, sandboxId, operationType, status, idempotencyKey, requestDigest,
                error, createdAt, updatedAt, versionNo, Optional.empty());
    }

    public SandboxOperationView(Long operationId, Long sandboxId, SandboxOperationType operationType,
            SandboxOperationStatus status, String idempotencyKey, String requestDigest,
            Optional<SandboxError> error, Instant createdAt, Instant updatedAt) {
        this(operationId, sandboxId, operationType, status, idempotencyKey, requestDigest,
                error, createdAt, updatedAt, 0L);
    }

    public SandboxOperationView {
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        operationId = requirePositive(operationId, "operationId");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        Objects.requireNonNull(operationType, "operationType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        requestDigest = requireDigest(requestDigest, "requestDigest");
        error = error == null ? Optional.empty() : error;
        origin = origin == null ? Optional.empty() : origin;
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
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
