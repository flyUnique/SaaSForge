package io.saasforge.payment.application;

import java.util.Objects;

public record ConfirmManualPaymentCommand(
        Long sourceAppId,
        Long tenantId,
        Long paymentId,
        Long attemptId,
        String providerTransactionId
) {

    public ConfirmManualPaymentCommand {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(paymentId, "paymentId must not be null");
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        if (sourceAppId <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
        if (providerTransactionId == null || providerTransactionId.isBlank()) {
            throw new IllegalArgumentException("providerTransactionId must not be blank");
        }
        providerTransactionId = providerTransactionId.trim();
    }

    @Override
    public String toString() {
        return "ConfirmManualPaymentCommand[sourceAppId=" + sourceAppId
                + ", tenantId=" + tenantId
                + ", paymentId=" + paymentId
                + ", attemptId=" + attemptId
                + ", providerTransactionId=<redacted>]";
    }
}
