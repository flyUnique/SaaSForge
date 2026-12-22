package io.saasforge.sandbox.core.runtime;

public enum SandboxErrorCategory {
    PERMANENT,
    RETRYABLE_BEFORE_ACCEPT,
    ACCEPTANCE_UNKNOWN,
    RESOURCE_EXHAUSTED,
    LEASE_LOST,
    CANCELLED
}
