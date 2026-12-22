package io.saasforge.payment.application;

import java.util.Objects;

public record ReconcilePaymentCommand(Long tenantId, Long sourceAppId, Long paymentId, Long attemptId) {

    public ReconcilePaymentCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(paymentId, "paymentId must not be null");
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        if (sourceAppId <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
    }
}
