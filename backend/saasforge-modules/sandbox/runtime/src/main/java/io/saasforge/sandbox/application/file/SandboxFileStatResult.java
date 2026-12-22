package io.saasforge.sandbox.application.file;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.Objects;

public record SandboxFileStatResult(
        Long sandboxId,
        Long operationId,
        SandboxWorkspacePath path,
        boolean directory,
        long sizeBytes,
        String digest
) {

    public SandboxFileStatResult {
        sandboxId = SandboxFileTransferValidation.positive(sandboxId, "sandboxId");
        operationId = SandboxFileTransferValidation.positive(operationId, "operationId");
        Objects.requireNonNull(path, "path must not be null");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must be non-negative");
        }
        digest = SandboxFileTransferValidation.digest(digest, "digest");
    }
}
