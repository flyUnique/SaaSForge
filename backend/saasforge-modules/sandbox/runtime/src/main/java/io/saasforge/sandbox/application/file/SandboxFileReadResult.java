package io.saasforge.sandbox.application.file;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.List;
import java.util.Objects;

public record SandboxFileReadResult(
        Long sandboxId,
        Long statOperationId,
        List<Long> readOperationIds,
        SandboxWorkspacePath path,
        byte[] bytes,
        long sizeBytes,
        String digest
) {

    public SandboxFileReadResult {
        sandboxId = SandboxFileTransferValidation.positive(sandboxId, "sandboxId");
        statOperationId = SandboxFileTransferValidation.positive(statOperationId, "statOperationId");
        readOperationIds = List.copyOf(Objects.requireNonNull(readOperationIds, "readOperationIds must not be null"));
        readOperationIds.forEach(operationId -> SandboxFileTransferValidation.positive(operationId, "readOperationId"));
        Objects.requireNonNull(path, "path must not be null");
        bytes = Objects.requireNonNull(bytes, "bytes must not be null").clone();
        if (sizeBytes < 0 || bytes.length != sizeBytes) {
            throw new IllegalArgumentException("sizeBytes must match bytes length");
        }
        digest = SandboxFileTransferValidation.digest(digest, "digest");
    }

    @Override
    public byte[] bytes() {
        return bytes.clone();
    }
}
