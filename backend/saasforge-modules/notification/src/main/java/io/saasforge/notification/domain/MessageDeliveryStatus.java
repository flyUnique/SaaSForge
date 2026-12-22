package io.saasforge.notification.domain;

public enum MessageDeliveryStatus {
    PENDING,
    SENDING,
    SENT,
    DELIVERED,
    READ,
    RETRYING,
    FAILED,
    CANCELLED,
    SUPPRESSED,
    UNKNOWN
}
