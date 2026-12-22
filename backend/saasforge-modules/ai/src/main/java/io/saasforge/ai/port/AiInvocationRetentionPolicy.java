package io.saasforge.ai.port;

import java.time.Duration;
import java.util.Objects;

public record AiInvocationRetentionPolicy(Duration governedResponseRetention) {

    public AiInvocationRetentionPolicy {
        Objects.requireNonNull(governedResponseRetention, "governedResponseRetention must not be null");
        if (governedResponseRetention.isZero() || governedResponseRetention.isNegative()) {
            throw new IllegalArgumentException("governedResponseRetention must be positive");
        }
    }
}
