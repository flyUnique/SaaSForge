package io.saasforge.sandbox.sessionruntime;

import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;

import java.time.Instant;
import java.util.Objects;

public record SandboxFunctionRuntimeSessionReplacementRequest(
        SandboxProviderInstanceReference instance,
        Instant expiresAt,
        SandboxFunctionRuntimeSessionReplacementStage sessionReplacementStage,
        long generation,
        String workspaceBinding,
        SandboxInstanceStatus returnStatus
) implements SandboxProviderRequest {

    public SandboxFunctionRuntimeSessionReplacementRequest {
        Objects.requireNonNull(instance, "instance must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        Objects.requireNonNull(sessionReplacementStage, "sessionReplacementStage must not be null");
        if (generation <= 1) {
            throw new IllegalArgumentException("replacement generation must be greater than one");
        }
        if (workspaceBinding == null || workspaceBinding.isBlank()
                || !workspaceBinding.equals(workspaceBinding.trim())) {
            throw new IllegalArgumentException("workspaceBinding must not be blank");
        }
        if (returnStatus != SandboxInstanceStatus.RUNNING && returnStatus != SandboxInstanceStatus.PAUSED) {
            throw new IllegalArgumentException("returnStatus must be RUNNING or PAUSED");
        }
    }
}
