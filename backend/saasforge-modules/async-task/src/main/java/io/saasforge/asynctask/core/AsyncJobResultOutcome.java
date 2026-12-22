package io.saasforge.asynctask.core;

public enum AsyncJobResultOutcome {
    SUCCEEDED,
    FAILED,
    WAITING_INPUT,
    WAITING_CALLBACK,
    CONTINUE,
    RESCHEDULE,
    CANCELLED
}
