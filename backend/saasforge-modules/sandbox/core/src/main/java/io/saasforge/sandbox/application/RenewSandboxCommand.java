package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.util.Objects;

public record RenewSandboxCommand(
        SandboxRuntimeScope scope,
        SandboxActorRef actor,
        Long sandboxId,
        long ttlSeconds,
        String idempotencyKey
) {

    public RenewSandboxCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        if (ttlSeconds <= 0) {
            throw new IllegalArgumentException("ttlSeconds must be positive");
        }
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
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
}
