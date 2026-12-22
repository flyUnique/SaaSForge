package io.saasforge.payment.port;

import io.saasforge.payment.domain.PaymentAttemptStatus;

import java.util.Objects;

public record PaymentChannelStartResult(
        Long attemptId,
        PaymentAttemptStatus attemptStatus,
        PaymentChannelLaunch launch
) {

    public PaymentChannelStartResult {
        Objects.requireNonNull(attemptStatus, "attemptStatus must not be null");
        Objects.requireNonNull(launch, "launch must not be null");
    }

    public PaymentChannelStartResult(PaymentAttemptStatus attemptStatus, PaymentChannelLaunch launch) {
        this(null, attemptStatus, launch);
    }
}
