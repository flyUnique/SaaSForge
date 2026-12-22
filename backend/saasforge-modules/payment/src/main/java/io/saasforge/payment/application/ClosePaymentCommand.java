package io.saasforge.payment.application;

import java.util.Objects;

public record ClosePaymentCommand(Long sourceAppId, Long tenantId, Long paymentId) {

    public ClosePaymentCommand {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(paymentId, "paymentId must not be null");
        if (sourceAppId <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
    }
}
