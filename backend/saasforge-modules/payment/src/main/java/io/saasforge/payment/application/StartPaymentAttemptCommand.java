package io.saasforge.payment.application;

import io.saasforge.payment.domain.PaymentChannel;

import java.util.Objects;

public record StartPaymentAttemptCommand(
        Long sourceAppId,
        Long tenantId,
        Long paymentId,
        PaymentChannel channel,
        String merchantProfileCode,
        String description,
        String payerReference
) {

    public StartPaymentAttemptCommand {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(paymentId, "paymentId must not be null");
        Objects.requireNonNull(channel, "channel must not be null");
        if (sourceAppId <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
        merchantProfileCode = requireText(merchantProfileCode, "merchantProfileCode");
        description = requireText(description, "description");
        if (payerReference != null && payerReference.isBlank()) {
            throw new IllegalArgumentException("payerReference must not be blank when present");
        }
    }

    @Override
    public String toString() {
        return "StartPaymentAttemptCommand[sourceAppId=" + sourceAppId
                + ", tenantId=" + tenantId
                + ", paymentId=" + paymentId
                + ", channel=" + channel
                + ", merchantProfileCode=" + merchantProfileCode
                + ", description=" + description
                + ", payerReference=<redacted>]";
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
