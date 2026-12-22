package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.Objects;

public record SandboxOperationResultRecord(
        SandboxRuntimeScope scope,
        Long sandboxId,
        Long operationId,
        Long processId,
        SandboxOperationType operationType,
        String payloadKind,
        String payloadDigest,
        String payloadJson,
        Instant createdAt
) {

    public SandboxOperationResultRecord {
        Objects.requireNonNull(scope, "scope must not be null");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        operationId = requirePositive(operationId, "operationId");
        if (processId != null) {
            processId = requirePositive(processId, "processId");
        }
        Objects.requireNonNull(operationType, "operationType must not be null");
        payloadKind = requireText(payloadKind, "payloadKind");
        payloadDigest = requireDigest(payloadDigest, "payloadDigest");
        payloadJson = requireText(payloadJson, "payloadJson");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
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
