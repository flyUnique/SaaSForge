package io.saasforge.payment.application;

import io.saasforge.payment.domain.Payment;
import io.saasforge.payment.domain.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public record PaymentView(
        Long paymentId,
        String paymentNo,
        String bizType,
        String bizId,
        BigDecimal amount,
        String currency,
        PaymentStatus status,
        Instant expiresAt,
        Instant succeededAt,
        boolean idempotent
) {

    public static PaymentView from(Payment payment, boolean idempotent) {
        Objects.requireNonNull(payment, "payment must not be null");
        return new PaymentView(
                payment.id(),
                payment.paymentNo(),
                payment.bizType(),
                payment.bizId(),
                payment.amount(),
                payment.currency(),
                payment.status(),
                payment.expiresAt(),
                payment.succeededAt(),
                idempotent
        );
    }
}
