package io.saasforge.messaging.core;

public enum MessageOutboxStatus {
    PENDING,
    RETRY,
    SENDING,
    SENT,
    FAILED
}
