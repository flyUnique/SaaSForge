package io.saasforge.sandbox.application.execution;

import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.port.SandboxArtifactReference;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record SandboxExecutionResult(
        Status status,
        Long sandboxId,
        Long processId,
        Long operationId,
        Integer exitCode,
        Map<String, Object> safeOutput,
        List<SandboxArtifactReference> artifacts,
        Map<String, Long> usage,
        SandboxError error,
        boolean sideEffectMayHaveOccurred
) {

    public enum Status {
        SUCCEEDED,
        FAILED,
        TIMED_OUT,
        UNKNOWN
    }

    public SandboxExecutionResult {
        Objects.requireNonNull(status, "status must not be null");
        positive(sandboxId, "sandboxId");
        if (processId != null) {
            positive(processId, "processId");
        }
        if (operationId != null) {
            positive(operationId, "operationId");
        }
        safeOutput = Map.copyOf(Objects.requireNonNull(safeOutput, "safeOutput must not be null"));
        artifacts = List.copyOf(Objects.requireNonNull(artifacts, "artifacts must not be null"));
        artifacts.forEach(artifact -> Objects.requireNonNull(artifact, "artifact must not be null"));
        usage = Map.copyOf(Objects.requireNonNull(usage, "usage must not be null"));
        if ((status == Status.UNKNOWN || status == Status.TIMED_OUT) && error == null) {
            throw new IllegalArgumentException("unknown or timeout execution requires a safe error");
        }
    }

    private static void positive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
