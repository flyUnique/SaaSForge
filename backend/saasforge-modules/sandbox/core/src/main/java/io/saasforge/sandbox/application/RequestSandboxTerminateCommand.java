package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.util.Objects;

public record RequestSandboxTerminateCommand(
        SandboxRuntimeScope scope,
        SandboxActorRef actor,
        Long sandboxId,
        String reason,
        String idempotencyKey
) {

    public RequestSandboxTerminateCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        reason = requireText(reason, "reason");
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
