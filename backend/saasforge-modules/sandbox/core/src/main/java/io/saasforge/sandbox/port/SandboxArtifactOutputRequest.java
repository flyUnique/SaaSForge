package io.saasforge.sandbox.port;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.Objects;

public record SandboxArtifactOutputRequest(
        Long sandboxId,
        Long operationId,
        String role,
        SandboxWorkspacePath workspacePath,
        String filename,
        String contentType,
        long sizeBytes,
        String digest,
        SandboxArtifactSource source,
        String idempotencyKey,
        SandboxArtifactArchiveWitness archiveWitness
) {

    public SandboxArtifactOutputRequest(Long sandboxId, Long operationId, String role, SandboxWorkspacePath workspacePath,
            String filename, String contentType, long sizeBytes, String digest, SandboxArtifactSource source,
            String idempotencyKey) {
        this(sandboxId, operationId, role, workspacePath, filename, contentType, sizeBytes, digest, source,
                idempotencyKey, null);
    }

    public SandboxArtifactOutputRequest {
        sandboxId = requirePositive(sandboxId, "sandboxId");
        operationId = requirePositive(operationId, "operationId");
        role = requireText(role, "role");
        Objects.requireNonNull(workspacePath, "workspacePath must not be null");
        filename = requireText(filename, "filename");
        contentType = requireText(contentType, "contentType");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must be non-negative");
        }
        digest = requireDigest(digest, "digest");
        Objects.requireNonNull(source, "source must not be null");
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

    private static String requireDigest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }
}
