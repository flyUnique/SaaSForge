package io.saasforge.payment.domain;

import java.time.Instant;
import java.util.Objects;

public record PaymentCallbackRecord(
        Long id,
        Long tenantId,
        Long paymentId,
        Long attemptId,
        PaymentChannel channel,
        String providerEventId,
        String payloadFingerprintSha256,
        PaymentCallbackRecordResult processingResult,
        Long versionNo,
        Instant createdAt,
        Instant updatedAt
) {

    public PaymentCallbackRecord {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(paymentId, "paymentId must not be null");
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(processingResult, "processingResult must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(providerEventId, "providerEventId must not be blank");
        requireText(payloadFingerprintSha256, "payloadFingerprintSha256 must not be blank");
        if (!payloadFingerprintSha256.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("payloadFingerprintSha256 must be a lowercase SHA-256 digest");
        }
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
