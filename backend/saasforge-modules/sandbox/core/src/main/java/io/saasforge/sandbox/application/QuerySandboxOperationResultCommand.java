package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.util.Objects;

public record QuerySandboxOperationResultCommand(
        SandboxRuntimeScope scope,
        SandboxActorRef actor,
        Long operationId
) {

    public QuerySandboxOperationResultCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        operationId = requirePositive(operationId, "operationId");
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
