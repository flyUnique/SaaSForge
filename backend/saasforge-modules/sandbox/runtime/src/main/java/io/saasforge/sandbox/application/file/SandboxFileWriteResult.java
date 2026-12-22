package io.saasforge.sandbox.application.file;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.List;
import java.util.Objects;

public record SandboxFileWriteResult(
        Long sandboxId,
        List<Long> operationIds,
        SandboxWorkspacePath path,
        long sizeBytes,
        String digest,
        int chunks
) {

    public SandboxFileWriteResult {
        sandboxId = SandboxFileTransferValidation.positive(sandboxId, "sandboxId");
        operationIds = List.copyOf(Objects.requireNonNull(operationIds, "operationIds must not be null"));
        operationIds.forEach(operationId -> SandboxFileTransferValidation.positive(operationId, "operationId"));
        Objects.requireNonNull(path, "path must not be null");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must be non-negative");
        }
        digest = SandboxFileTransferValidation.digest(digest, "digest");
        if (chunks <= 0 || chunks != operationIds.size()) {
            throw new IllegalArgumentException("chunks must match operationIds size");
        }
    }
}
