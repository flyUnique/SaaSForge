package io.saasforge.scheduledtask.core.model;

public enum ScheduledTaskConcurrencyPolicy {
    SKIP_IF_RUNNING,
    ALLOW,
    REPLACE
}
