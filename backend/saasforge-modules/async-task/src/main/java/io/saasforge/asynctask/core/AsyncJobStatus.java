package io.saasforge.asynctask.core;

public enum AsyncJobStatus {
    PENDING,
    RUNNING,
    WAITING_RETRY,
    WAITING_INPUT,
    WAITING_CALLBACK,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    TIMEOUT;

    public boolean canRetry() {
        return this == FAILED || this == TIMEOUT;
    }

    public boolean canCancel() {
        return this == PENDING || this == RUNNING || this == WAITING_RETRY
                || this == WAITING_INPUT || this == WAITING_CALLBACK;
    }
}
