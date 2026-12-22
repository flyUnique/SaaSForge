package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.runtime.SandboxError;

import java.util.Objects;
import java.util.Optional;

public record SandboxProviderEventAcceptance(
        Status status,
        Optional<SandboxError> error
) {

    public SandboxProviderEventAcceptance {
        Objects.requireNonNull(status, "status must not be null");
        error = error == null ? Optional.empty() : error;
        if (status != Status.REJECTED && error.isPresent()) {
            throw new IllegalArgumentException("only rejected event acceptance may carry an error");
        }
        if (status == Status.REJECTED && error.isEmpty()) {
            throw new IllegalArgumentException("rejected event acceptance requires an error");
        }
    }

    public static SandboxProviderEventAcceptance acceptedNew() {
        return new SandboxProviderEventAcceptance(Status.ACCEPTED, Optional.empty());
    }

    public static SandboxProviderEventAcceptance acceptedDuplicate() {
        return new SandboxProviderEventAcceptance(Status.DUPLICATE, Optional.empty());
    }

    public static SandboxProviderEventAcceptance rejected(SandboxError error) {
        return new SandboxProviderEventAcceptance(Status.REJECTED, Optional.of(error));
    }

    public enum Status {
        ACCEPTED,
        DUPLICATE,
        REJECTED
    }
}
