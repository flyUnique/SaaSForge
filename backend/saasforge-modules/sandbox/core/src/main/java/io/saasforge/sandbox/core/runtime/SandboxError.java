package io.saasforge.sandbox.core.runtime;

import java.util.Objects;

public record SandboxError(
        String code,
        SandboxErrorCategory category,
        String safeMessage,
        boolean retryableBeforeAccept
) {

    public SandboxError {
        if (code == null || !code.matches("^SANDBOX_[A-Z0-9_]+$")) {
            throw new IllegalArgumentException("code must be a stable sandbox error code");
        }
        Objects.requireNonNull(category, "category must not be null");
        if (safeMessage == null || safeMessage.isBlank()) {
            throw new IllegalArgumentException("safeMessage must not be blank");
        }
    }
}
