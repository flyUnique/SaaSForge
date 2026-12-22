package io.saasforge.sandbox.application.file;

import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.time.Duration;
import java.util.Objects;

public record ReadSandboxFileCommand(
        SandboxRuntimeScope scope,
        SandboxActorRef actor,
        Long sandboxId,
        SandboxWorkspacePath path,
        long maximumBytes,
        Duration waitTimeout,
        String idempotencyKey
) {

    public ReadSandboxFileCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        sandboxId = SandboxFileTransferValidation.positive(sandboxId, "sandboxId");
        Objects.requireNonNull(path, "path must not be null");
        if (maximumBytes < 0 || maximumBytes > 64 * 1024 * 1024) {
            throw new IllegalArgumentException("maximumBytes is outside the allowed range");
        }
        waitTimeout = SandboxFileTransferValidation.boundedDuration(waitTimeout, "waitTimeout");
        idempotencyKey = SandboxFileTransferValidation.nonBlank(idempotencyKey, "idempotencyKey");
    }
}
