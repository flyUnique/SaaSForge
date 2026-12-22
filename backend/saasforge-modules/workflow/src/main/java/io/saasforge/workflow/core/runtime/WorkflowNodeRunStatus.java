package io.saasforge.workflow.core.runtime;

public enum WorkflowNodeRunStatus {
    BLOCKED,
    READY,
    RUNNING,
    SKIPPED,
    SUCCEEDED,
    WAITING_SIGNAL,
    WAITING_TIMER,
    WAITING_APPROVAL,
    RETRY_SCHEDULED,
    HANDLED_FAILURE,
    FAILED,
    RECONCILIATION_REQUIRED,
    CANCELLED
}
