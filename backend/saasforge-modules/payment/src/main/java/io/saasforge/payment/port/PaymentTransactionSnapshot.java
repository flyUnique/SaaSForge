package io.saasforge.payment.port;

import io.saasforge.payment.domain.PaymentChannel;

import java.math.BigDecimal;
import java.util.Objects;

public record PaymentTransactionSnapshot(
        PaymentChannel channel,
        String merchantTradeNo,
        String providerTransactionId,
        BigDecimal amount,
        String currency,
        State state
) {
    public enum State { PENDING, SUCCEEDED, CLOSED }

    public PaymentTransactionSnapshot(PaymentChannel channel, String merchantTradeNo, String providerTransactionId,
            BigDecimal amount, String currency, boolean succeeded) {
        this(channel, merchantTradeNo, providerTransactionId, amount, currency, succeeded ? State.SUCCEEDED : State.PENDING);
    }

    public boolean succeeded() { return state == State.SUCCEEDED; }

    public boolean closed() { return state == State.CLOSED; }

    public PaymentTransactionSnapshot {
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(amount, "amount must not be null");
        requireText(merchantTradeNo, "merchantTradeNo must not be blank");
        requireOptionalText(providerTransactionId, "providerTransactionId must not be blank when present");
        validateAmount(amount);
        validateCurrency(currency);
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

    private static void requireOptionalText(String value, String message) {
        if (value != null && value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
