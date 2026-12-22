package io.saasforge.sandbox.port;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.Objects;

public record SandboxArtifactInputRequest(
        Long sandboxId,
        SandboxArtifactReference reference,
        SandboxWorkspacePath targetPath,
        String purpose,
        SandboxInlineInputWitness witness
) {

    public SandboxArtifactInputRequest(Long sandboxId, SandboxArtifactReference reference, SandboxWorkspacePath targetPath,
            String purpose) {
        this(sandboxId, reference, targetPath, purpose, null);
    }

    public SandboxArtifactInputRequest {
        sandboxId = requirePositive(sandboxId, "sandboxId");
        Objects.requireNonNull(reference, "reference must not be null");
        Objects.requireNonNull(targetPath, "targetPath must not be null");
        purpose = requireText(purpose, "purpose");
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
}
