package io.saasforge.payment.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public record Payment(
        Long id,
        String paymentNo,
        Long tenantId,
        Long sourceAppId,
        String bizType,
        String bizId,
        BigDecimal amount,
        String currency,
        PaymentStatus status,
        Instant expiresAt,
        String idempotencyKey,
        Instant succeededAt,
        Long versionNo,
        Instant createdAt,
        Instant updatedAt
) {

    public Payment {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(amount, "amount must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(paymentNo, "paymentNo must not be blank");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(idempotencyKey, "idempotencyKey must not be blank");
        if (sourceAppId <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
        validateAmount(amount);
        validateCurrency(currency);
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        if (status == PaymentStatus.SUCCEEDED && succeededAt == null) {
            throw new IllegalArgumentException("succeededAt must not be null for a succeeded payment");
        }
        if (status != PaymentStatus.SUCCEEDED && succeededAt != null) {
            throw new IllegalArgumentException("succeededAt must be null unless payment succeeded");
        }
    }

    public Payment markSucceeded(Instant now) {
        requirePending("succeed");
        Objects.requireNonNull(now, "now must not be null");
        return new Payment(
                id, paymentNo, tenantId, sourceAppId, bizType, bizId, amount, currency, PaymentStatus.SUCCEEDED,
                expiresAt, idempotencyKey, now, versionNo, createdAt, now
        );
    }

    public Payment close(Instant now) {
        requirePending("close");
        Objects.requireNonNull(now, "now must not be null");
        return new Payment(
                id, paymentNo, tenantId, sourceAppId, bizType, bizId, amount, currency, PaymentStatus.CLOSED,
                expiresAt, idempotencyKey, null, versionNo, createdAt, now
        );
    }

    private void requirePending(String action) {
        if (status != PaymentStatus.PENDING) {
            throw new IllegalStateException("cannot " + action + " payment in status " + status);
        }
    }

    private static void validateAmount(BigDecimal amount) {
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        if (amount.scale() != 2) {
            throw new IllegalArgumentException("amount must have scale 2");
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
