package io.saasforge.payment.port;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public record PaymentChannelStartRequest(
        Long tenantId,
        Long sourceAppId,
        Long paymentId,
        Long attemptId,
        String merchantTradeNo,
        BigDecimal amount,
        String currency,
        String description,
        Instant expiresAt,
        String payerReference
) {

    public PaymentChannelStartRequest {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(paymentId, "paymentId must not be null");
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        Objects.requireNonNull(amount, "amount must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        requireText(merchantTradeNo, "merchantTradeNo must not be blank");
        requireText(description, "description must not be blank");
        validateAmount(amount);
        validateCurrency(currency);
        if (payerReference != null && payerReference.isBlank()) {
            throw new IllegalArgumentException("payerReference must not be blank when present");
        }
    }

    @Override
    public String toString() {
        return "PaymentChannelStartRequest[tenantId=" + tenantId
                + ", sourceAppId=" + sourceAppId
                + ", paymentId=" + paymentId
                + ", attemptId=" + attemptId
                + ", merchantTradeNo=" + merchantTradeNo
                + ", amount=" + amount
                + ", currency=" + currency
                + ", description=" + description
                + ", expiresAt=" + expiresAt
                + ", payerReference=<redacted>]";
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
