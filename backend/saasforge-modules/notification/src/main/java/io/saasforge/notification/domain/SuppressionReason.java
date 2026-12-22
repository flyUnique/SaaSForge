package io.saasforge.notification.domain;

public enum SuppressionReason {
    RATE_LIMITED,
    NO_RECIPIENT_ADDRESS,
    CHANNEL_DISABLED,
    ACCOUNT_QUOTA_EXCEEDED,
    BOUNCE_SUPPRESSED,
    COMPLAINT_SUPPRESSED
}
