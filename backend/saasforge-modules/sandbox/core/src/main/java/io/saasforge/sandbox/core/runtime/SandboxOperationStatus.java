package io.saasforge.sandbox.core.runtime;

public enum SandboxOperationStatus {
    PENDING,
    IN_FLIGHT,
    ACCEPTED,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    UNKNOWN
}
