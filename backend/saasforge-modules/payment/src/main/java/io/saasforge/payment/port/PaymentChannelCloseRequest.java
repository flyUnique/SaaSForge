package io.saasforge.payment.port;

import java.util.Objects;

public record PaymentChannelCloseRequest(
        Long tenantId,
        Long sourceAppId,
        Long paymentId,
        Long attemptId,
        String merchantTradeNo
) {

    public PaymentChannelCloseRequest {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(paymentId, "paymentId must not be null");
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        requireText(merchantTradeNo, "merchantTradeNo must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
