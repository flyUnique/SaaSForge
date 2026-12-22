package io.saasforge.payment.domain;

public enum PaymentAttemptStatus {
    INITIATING,
    AWAITING_PAYMENT,
    WAITING_MANUAL_CONFIRMATION,
    SUCCEEDED,
    FAILED,
    CLOSED
}
