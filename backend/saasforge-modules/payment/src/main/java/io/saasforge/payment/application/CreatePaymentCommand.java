package io.saasforge.payment.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public record CreatePaymentCommand(
        Long sourceAppId,
        Long tenantId,
        String bizType,
        String bizId,
        BigDecimal amount,
        String currency,
        Instant expiresAt,
        String idempotencyKey
) {

    public CreatePaymentCommand {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        bizType = requireText(bizType, "bizType");
        bizId = requireText(bizId, "bizId");
        amount = Objects.requireNonNull(amount, "amount must not be null");
        currency = requireCurrency(currency);
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        if (amount.signum() <= 0 || amount.scale() != 2) {
            throw new IllegalArgumentException("amount must be positive with scale 2");
        }
        if (sourceAppId <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
    }

    private static String requireCurrency(String value) {
        String currency = requireText(value, "currency");
        if (!currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("currency must be a three-letter uppercase code");
        }
        return currency;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
