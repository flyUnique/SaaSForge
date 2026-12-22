package io.saasforge.sandbox.core.runtime;

public enum SandboxProcessStatus {
    QUEUED,
    STARTING,
    RUNNING,
    EXITED,
    FAILED,
    CANCELLED,
    TIMED_OUT,
    UNKNOWN
}
