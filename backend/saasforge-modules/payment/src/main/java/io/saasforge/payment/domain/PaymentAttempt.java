package io.saasforge.payment.domain;

import java.time.Instant;
import java.util.Objects;

public record PaymentAttempt(
        Long id,
        Long tenantId,
        Long paymentId,
        PaymentChannel channel,
        String merchantProfileCode,
        String merchantTradeNo,
        String providerTransactionId,
        PaymentAttemptStatus status,
        String failureCode,
        Instant succeededAt,
        Instant closedAt,
        Long versionNo,
        Instant createdAt,
        Instant updatedAt
) {

    public PaymentAttempt {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(paymentId, "paymentId must not be null");
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(merchantProfileCode, "merchantProfileCode must not be blank");
        requireText(merchantTradeNo, "merchantTradeNo must not be blank");
        requireOptionalText(providerTransactionId, "providerTransactionId must not be blank when present");
        requireOptionalText(failureCode, "failureCode must not be blank when present");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        if (status == PaymentAttemptStatus.SUCCEEDED && succeededAt == null) {
            throw new IllegalArgumentException("succeededAt must not be null for a succeeded payment attempt");
        }
        if (status != PaymentAttemptStatus.SUCCEEDED && succeededAt != null) {
            throw new IllegalArgumentException("succeededAt must be null unless payment attempt succeeded");
        }
        if (status == PaymentAttemptStatus.CLOSED && closedAt == null) {
            throw new IllegalArgumentException("closedAt must not be null for a closed payment attempt");
        }
        if (status != PaymentAttemptStatus.CLOSED && closedAt != null) {
            throw new IllegalArgumentException("closedAt must be null unless payment attempt closed");
        }
        if (status == PaymentAttemptStatus.FAILED && failureCode == null) {
            throw new IllegalArgumentException("failureCode must not be null for a failed payment attempt");
        }
        if (status != PaymentAttemptStatus.FAILED && failureCode != null) {
            throw new IllegalArgumentException("failureCode must be null unless payment attempt failed");
        }
    }

    public PaymentAttempt awaitingPayment(Instant now) {
        return withStatus(PaymentAttemptStatus.AWAITING_PAYMENT, null, null, null, now);
    }

    public PaymentAttempt waitingManualConfirmation(Instant now) {
        return withStatus(PaymentAttemptStatus.WAITING_MANUAL_CONFIRMATION, null, null, null, now);
    }

    public PaymentAttempt succeed(String providerTransactionId, Instant now) {
        requireActive("succeed");
        requireText(providerTransactionId, "providerTransactionId must not be blank");
        Objects.requireNonNull(now, "now must not be null");
        return new PaymentAttempt(
                id, tenantId, paymentId, channel, merchantProfileCode, merchantTradeNo, providerTransactionId,
                PaymentAttemptStatus.SUCCEEDED, null, now, null, versionNo, createdAt, now
        );
    }

    public PaymentAttempt fail(String failureCode, Instant now) {
        requireActive("fail");
        requireText(failureCode, "failureCode must not be blank");
        Objects.requireNonNull(now, "now must not be null");
        return new PaymentAttempt(
                id, tenantId, paymentId, channel, merchantProfileCode, merchantTradeNo, providerTransactionId,
                PaymentAttemptStatus.FAILED, failureCode, null, null, versionNo, createdAt, now
        );
    }

    public PaymentAttempt retry(Instant now) {
        if (status != PaymentAttemptStatus.FAILED) {
            throw new IllegalStateException("cannot retry payment attempt in status " + status);
        }
        Objects.requireNonNull(now, "now must not be null");
        return new PaymentAttempt(
                id, tenantId, paymentId, channel, merchantProfileCode, merchantTradeNo, providerTransactionId,
                PaymentAttemptStatus.INITIATING, null, null, null, versionNo, createdAt, now
        );
    }

    public PaymentAttempt close(Instant now) {
        requireActive("close");
        Objects.requireNonNull(now, "now must not be null");
        return new PaymentAttempt(
                id, tenantId, paymentId, channel, merchantProfileCode, merchantTradeNo, providerTransactionId,
                PaymentAttemptStatus.CLOSED, null, null, now, versionNo, createdAt, now
        );
    }

    private PaymentAttempt withStatus(
            PaymentAttemptStatus nextStatus,
            String nextProviderTransactionId,
            String nextFailureCode,
            Instant nextSucceededAt,
            Instant now
    ) {
        if (status != PaymentAttemptStatus.INITIATING) {
            throw new IllegalStateException("cannot start payment attempt in status " + status);
        }
        Objects.requireNonNull(now, "now must not be null");
        return new PaymentAttempt(
                id, tenantId, paymentId, channel, merchantProfileCode, merchantTradeNo, nextProviderTransactionId,
                nextStatus, nextFailureCode, nextSucceededAt, null, versionNo, createdAt, now
        );
    }

    private void requireActive(String action) {
        if (status != PaymentAttemptStatus.INITIATING
                && status != PaymentAttemptStatus.AWAITING_PAYMENT
                && status != PaymentAttemptStatus.WAITING_MANUAL_CONFIRMATION) {
            throw new IllegalStateException("cannot " + action + " payment attempt in status " + status);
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
