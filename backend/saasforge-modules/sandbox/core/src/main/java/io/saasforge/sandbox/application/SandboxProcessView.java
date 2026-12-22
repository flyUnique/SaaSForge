package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public record SandboxProcessView(
        Long processId,
        Long sandboxId,
        SandboxProcessStatus status,
        String executable,
        Optional<Integer> exitCode,
        Instant createdAt,
        Instant updatedAt
) {

    public SandboxProcessView {
        processId = requirePositive(processId, "processId");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        Objects.requireNonNull(status, "status must not be null");
        executable = requireText(executable, "executable");
        exitCode = exitCode == null ? Optional.empty() : exitCode;
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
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
