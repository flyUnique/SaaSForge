package io.saasforge.sandbox.port;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.Objects;

public record SandboxArtifactReference(
        Long artifactId,
        Long sandboxId,
        String role,
        SandboxWorkspacePath workspacePath,
        String fileCode,
        String contentType,
        long sizeBytes,
        String digest
) {

    public SandboxArtifactReference {
        artifactId = requirePositive(artifactId, "artifactId");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        role = requireText(role, "role");
        Objects.requireNonNull(workspacePath, "workspacePath must not be null");
        fileCode = requireText(fileCode, "fileCode");
        contentType = requireText(contentType, "contentType");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must be non-negative");
        }
        digest = requireDigest(digest, "digest");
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
