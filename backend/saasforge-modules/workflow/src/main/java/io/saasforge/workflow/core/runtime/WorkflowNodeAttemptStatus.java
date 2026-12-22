package io.saasforge.workflow.core.runtime;

public enum WorkflowNodeAttemptStatus {
    QUEUED,
    CLAIMED,
    RUNNING,
    SUCCEEDED,
    WAITING_SIGNAL,
    WAITING_TIMER,
    WAITING_APPROVAL,
    RETRYABLE_FAILED,
    TERMINAL_FAILED,
    TIMED_OUT,
    CANCELLED,
    UNKNOWN
}
