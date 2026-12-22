package io.saasforge.retention.core;

import java.time.Duration;
import java.util.Objects;

public record RetentionPolicyView(
        String targetCode,
        int order,
        RetentionAction action,
        Duration defaultAge,
        Duration minimumAge,
        boolean recordDeadline
) {
    public RetentionPolicyView {
        if (targetCode == null || targetCode.isBlank()) {
            throw new IllegalArgumentException("targetCode must not be blank");
        }
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(defaultAge, "defaultAge must not be null");
        Objects.requireNonNull(minimumAge, "minimumAge must not be null");
        if (defaultAge.isNegative() || minimumAge.isNegative()) {
            throw new IllegalArgumentException("retention ages must not be negative");
        }
        if (defaultAge.compareTo(minimumAge) < 0) {
            throw new IllegalArgumentException("defaultAge must not be less than minimumAge");
        }
    }
}
