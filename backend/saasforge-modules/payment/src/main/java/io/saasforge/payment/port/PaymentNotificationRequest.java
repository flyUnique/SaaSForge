package io.saasforge.payment.port;

import java.util.Map;
import java.util.Objects;

public record PaymentNotificationRequest(Map<String, String> headers, String rawBody) {

    public PaymentNotificationRequest {
        headers = Map.copyOf(Objects.requireNonNull(headers, "headers must not be null"));
        if (rawBody == null || rawBody.isBlank()) {
            throw new IllegalArgumentException("rawBody must not be blank");
        }
    }

    @Override
    public String toString() {
        return "PaymentNotificationRequest[headerNames=" + headers.keySet() + ", rawBody=<redacted>]";
    }
}
