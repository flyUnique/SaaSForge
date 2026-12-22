package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

public interface SandboxArtifactPort {

    SandboxArtifactReference stageInput(SandboxRuntimeScope scope, SandboxArtifactStagingRequest request);

    default boolean supportsManagedInputStaging() {
        return false;
    }

    SandboxArtifactSource authorizeInput(SandboxRuntimeScope scope, SandboxArtifactInputRequest request);

    SandboxArtifactReference archiveOutput(SandboxRuntimeScope scope, SandboxArtifactOutputRequest request);
    default boolean supportsConfirmedOutputRecovery() {
        return false;
    }

    /** Local publication of a confirmed original after the execution's termination. */
    default SandboxArtifactReference recoverConfirmedOutput(SandboxRuntimeScope scope, SandboxArtifactOutputRequest request,
            Long terminationOperationId) {
        throw new UnsupportedOperationException("Sandbox confirmed output recovery is unavailable");
    }
}
