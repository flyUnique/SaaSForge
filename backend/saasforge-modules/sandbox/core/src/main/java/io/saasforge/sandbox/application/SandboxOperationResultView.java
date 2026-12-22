package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public record SandboxOperationResultView(
        Long operationId,
        SandboxRuntimeScope scope,
        Long sandboxId,
        Optional<Long> processId,
        SandboxOperationType operationType,
        String payloadKind,
        Map<String, Object> payload,
        String payloadDigest,
        Instant createdAt
) {

    public SandboxOperationResultView {
        operationId = requirePositive(operationId, "operationId");
        Objects.requireNonNull(scope, "scope must not be null");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        processId = processId == null ? Optional.empty() : processId;
        processId.ifPresent(id -> requirePositive(id, "processId"));
        Objects.requireNonNull(operationType, "operationType must not be null");
        payloadKind = requireText(payloadKind, "payloadKind");
        Objects.requireNonNull(payload, "payload must not be null");
        payload = Map.copyOf(payload);
        payloadDigest = requireDigest(payloadDigest, "payloadDigest");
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
