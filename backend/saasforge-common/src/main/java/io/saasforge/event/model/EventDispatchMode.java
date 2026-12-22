package io.saasforge.event.model;

public enum EventDispatchMode {
    SYNC_IN_TX,
    SYNC_AFTER_COMMIT,
    ASYNC_JOB,
    MQ_ASYNC
}
