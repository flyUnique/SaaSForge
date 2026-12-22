package io.saasforge.sandbox.application.file;

import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.time.Duration;
import java.util.Objects;

public record WriteSandboxFileCommand(
        SandboxRuntimeScope scope,
        SandboxActorRef actor,
        Long sandboxId,
        SandboxWorkspacePath path,
        byte[] bytes,
        Duration waitTimeout,
        String idempotencyKey
) {

    public WriteSandboxFileCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        sandboxId = SandboxFileTransferValidation.positive(sandboxId, "sandboxId");
        Objects.requireNonNull(path, "path must not be null");
        bytes = Objects.requireNonNull(bytes, "bytes must not be null").clone();
        if (bytes.length > 64 * 1024 * 1024) {
            throw new IllegalArgumentException("file exceeds 64 MiB transfer limit");
        }
        waitTimeout = SandboxFileTransferValidation.boundedDuration(waitTimeout, "waitTimeout");
        idempotencyKey = SandboxFileTransferValidation.nonBlank(idempotencyKey, "idempotencyKey");
    }

    @Override
    public byte[] bytes() {
        return bytes.clone();
    }
}
