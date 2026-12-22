package io.saasforge.sandbox.application.execution;

import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.Objects;

public record SandboxInputArtifactRef(
        SandboxArtifactReference reference,
        SandboxWorkspacePath targetPath,
        long maximumBytes,
        String purpose
) {

    public SandboxInputArtifactRef {
        Objects.requireNonNull(reference, "reference must not be null");
        Objects.requireNonNull(targetPath, "targetPath must not be null");
        if (maximumBytes < 0) {
            throw new IllegalArgumentException("maximumBytes must be non-negative");
        }
        if (reference.sizeBytes() > maximumBytes) {
            throw new IllegalArgumentException("reference size exceeds maximumBytes");
        }
        purpose = nonBlank(purpose, "purpose");
    }

    private static String nonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
