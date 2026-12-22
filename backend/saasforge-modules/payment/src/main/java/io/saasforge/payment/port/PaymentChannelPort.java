package io.saasforge.payment.port;

import io.saasforge.payment.domain.PaymentChannel;

public interface PaymentChannelPort {

    PaymentChannel channel();

    /** Durable channels can resume one locally interrupted start under its original attempt. */
    default boolean resumesOriginalStart() {
        return false;
    }

    /** Invoked in the transaction that reserves the original attempt for a durable start. */
    default void reserveStart(PaymentChannelStartRequest request, boolean newAttempt) { }

    /** Checks under the original payment lock before publishing a definite local start failure. */
    default boolean mayFailStart(PaymentChannelStartRequest request) {
        return true;
    }

    PaymentChannelStartResult start(PaymentChannelStartRequest request);

    default PaymentChannelStartResult recoverStart(PaymentChannelStartRequest request) {
        throw new UnsupportedOperationException("Payment channel does not recover prior starts");
    }

    PaymentTransactionSnapshot query(PaymentChannelQuery request);

    void close(PaymentChannelCloseRequest request);

    VerifiedPaymentNotification verifyAndParse(PaymentNotificationRequest request);
}
