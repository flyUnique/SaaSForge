package io.saasforge.notification.domain;

public enum MessageRequestStatus {
    CREATED,
    RENDERED,
    DISPATCHING,
    COMPLETED,
    PARTIAL_FAILED,
    FAILED,
    CANCELLED
}
