package io.saasforge.sandbox.application.file;

import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.time.Duration;
import java.util.Objects;

public record StatSandboxFileCommand(
        SandboxRuntimeScope scope,
        SandboxActorRef actor,
        Long sandboxId,
        SandboxWorkspacePath path,
        Duration waitTimeout,
        String idempotencyKey
) {

    public StatSandboxFileCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        sandboxId = SandboxFileTransferValidation.positive(sandboxId, "sandboxId");
        Objects.requireNonNull(path, "path must not be null");
        waitTimeout = SandboxFileTransferValidation.boundedDuration(waitTimeout, "waitTimeout");
        idempotencyKey = SandboxFileTransferValidation.nonBlank(idempotencyKey, "idempotencyKey");
    }
}
