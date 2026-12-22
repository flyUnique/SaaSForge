package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record StartSandboxProcessCommand(
        SandboxRuntimeScope scope,
        SandboxActorRef actor,
        Long sandboxId,
        String executable,
        List<String> args,
        SandboxWorkspacePath cwd,
        Map<String, String> environmentLiterals,
        SandboxProcessLimits limits,
        String idempotencyKey,
        boolean pty
) {

    public StartSandboxProcessCommand(SandboxRuntimeScope scope, SandboxActorRef actor, Long sandboxId,
            String executable, List<String> args, SandboxWorkspacePath cwd,
            Map<String, String> environmentLiterals,
            SandboxProcessLimits limits, String idempotencyKey) {
        this(scope, actor, sandboxId, executable, args, cwd, environmentLiterals, limits, idempotencyKey, false);
    }

    public StartSandboxProcessCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        executable = requireText(executable, "executable");
        Objects.requireNonNull(args, "args must not be null");
        args = List.copyOf(args);
        Objects.requireNonNull(cwd, "cwd must not be null");
        Objects.requireNonNull(environmentLiterals, "environmentLiterals must not be null");
        environmentLiterals = Map.copyOf(environmentLiterals);
        Objects.requireNonNull(limits, "limits must not be null");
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
