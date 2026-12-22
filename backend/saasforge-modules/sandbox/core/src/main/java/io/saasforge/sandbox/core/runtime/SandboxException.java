package io.saasforge.sandbox.core.runtime;

import java.util.Objects;

public class SandboxException extends RuntimeException {

    private final SandboxError error;

    public SandboxException(SandboxError error) {
        super(Objects.requireNonNull(error, "error must not be null").safeMessage());
        this.error = error;
    }

    public SandboxException(SandboxError error, Throwable cause) {
        super(Objects.requireNonNull(error, "error must not be null").safeMessage(), cause);
        this.error = error;
    }

    public SandboxError error() {
        return error;
    }
}
