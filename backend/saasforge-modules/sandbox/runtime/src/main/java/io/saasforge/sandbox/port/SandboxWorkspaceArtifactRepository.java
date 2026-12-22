package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.time.Instant;
import java.util.Optional;

public interface SandboxWorkspaceArtifactRepository {

    void insert(SandboxWorkspaceArtifactRecord artifact);

    Optional<SandboxWorkspaceArtifactRecord> findById(SandboxRuntimeScope scope, Long id);

    default Optional<SandboxWorkspaceArtifactRecord> findOutput(SandboxRuntimeScope scope, Long sandboxId,
            Long operationId, SandboxWorkspacePath path) {
        throw new UnsupportedOperationException("sandbox archive lookup is unavailable");
    }

    default Optional<SandboxWorkspaceArtifactRecord> findInput(SandboxRuntimeScope scope, Long sandboxId,
            Long operationId, SandboxWorkspacePath path) {
        throw new UnsupportedOperationException("sandbox input lookup is unavailable");
    }

    record SandboxWorkspaceArtifactRecord(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String role,
            SandboxWorkspacePath workspacePath,
            String fileCode,
            String contentType,
            long sizeBytes,
            String digest,
            Instant createdAt
    ) {
    }
}
