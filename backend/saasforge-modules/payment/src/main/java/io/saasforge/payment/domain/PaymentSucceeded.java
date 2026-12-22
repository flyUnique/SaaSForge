package io.saasforge.payment.domain;

import io.saasforge.event.model.DomainEvent;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;

public record PaymentSucceeded(
        Long paymentId,
        String paymentNo,
        String bizType,
        String bizId,
        BigDecimal amount,
        String currency
) implements DomainEvent {

    public static final String EVENT_TYPE = "payment.succeeded";

    public PaymentSucceeded {
        Objects.requireNonNull(paymentId, "paymentId must not be null");
        Objects.requireNonNull(amount, "amount must not be null");
        requireText(paymentNo, "paymentNo must not be blank");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        validateAmount(amount);
        validateCurrency(currency);
    }

    public static PaymentSucceeded from(Payment payment) {
        Objects.requireNonNull(payment, "payment must not be null");
        if (payment.status() != PaymentStatus.SUCCEEDED) {
            throw new IllegalArgumentException("payment must have succeeded");
        }
        return new PaymentSucceeded(
                payment.id(), payment.paymentNo(), payment.bizType(), payment.bizId(), payment.amount(), payment.currency()
        );
    }

    @Override
    public String eventType() {
        return EVENT_TYPE;
    }

    @Override
    public String aggregateType() {
        return "payment";
    }

    @Override
    public String aggregateId() {
        return paymentId.toString();
    }

    @Override
    public Map<String, Object> payload() {
        return Map.of(
                "paymentId", paymentId,
                "paymentNo", paymentNo,
                "bizType", bizType,
                "bizId", bizId,
                "amount", amount,
                "currency", currency
        );
    }

    private static void validateAmount(BigDecimal amount) {
        if (amount.signum() <= 0 || amount.scale() != 2) {
            throw new IllegalArgumentException("amount must be positive with scale 2");
        }
    }

    private static void validateCurrency(String currency) {
        requireText(currency, "currency must not be blank");
        if (!currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("currency must be a three-letter uppercase code");
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
