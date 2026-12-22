package io.saasforge.notification.port;

public enum SendFailureDisposition {
    RETRYABLE,
    /** The owning adapter proved no acceptance. The outcome may release its persisted effect. */
    RETRYABLE_WITHOUT_ACCEPTANCE,
    PERMANENT,
    UNKNOWN
}
