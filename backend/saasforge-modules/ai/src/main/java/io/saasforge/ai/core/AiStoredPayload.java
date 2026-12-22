package io.saasforge.ai.core;

import java.util.Objects;

public record AiStoredPayload(String payload, AiPayloadDigest fingerprint) {

    public AiStoredPayload {
        Objects.requireNonNull(fingerprint, "fingerprint must not be null");
        if (payload != null && payload.isBlank()) {
            throw new IllegalArgumentException("payload must not be blank");
        }
    }
    @Override
    public String toString() {
        return "AiStoredPayload[digest=" + fingerprint.digest() + ", available=" + (payload != null) + "]";
    }
}
