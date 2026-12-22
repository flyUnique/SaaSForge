package io.saasforge.sandbox.core.runtime;

public enum SandboxInstanceStatus {
    REQUESTED,
    PROVISIONING,
    RUNNING,
    PAUSING,
    PAUSED,
    RESUMING,
    ROTATING,
    TERMINATING,
    TERMINATED,
    EXPIRED,
    FAILED
}
