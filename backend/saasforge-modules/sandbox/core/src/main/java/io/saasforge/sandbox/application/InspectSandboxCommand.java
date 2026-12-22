package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.util.Objects;

public record InspectSandboxCommand(
        SandboxRuntimeScope scope,
        SandboxActorRef actor,
        Long sandboxId
) {

    public InspectSandboxCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        sandboxId = requirePositive(sandboxId, "sandboxId");
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
