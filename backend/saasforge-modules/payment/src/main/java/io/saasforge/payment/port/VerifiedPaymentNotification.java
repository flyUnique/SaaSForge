package io.saasforge.payment.port;

import io.saasforge.payment.domain.PaymentChannel;

import java.math.BigDecimal;
import java.util.Objects;

public record VerifiedPaymentNotification(
        PaymentChannel channel,
        String providerEventId,
        String merchantTradeNo,
        String providerTransactionId,
        BigDecimal amount,
        String currency
) {

    public VerifiedPaymentNotification {
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(amount, "amount must not be null");
        requireText(providerEventId, "providerEventId must not be blank");
        requireText(merchantTradeNo, "merchantTradeNo must not be blank");
        requireText(providerTransactionId, "providerTransactionId must not be blank");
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
}
