package io.saasforge.retention.core;

import java.util.Objects;
import java.util.Set;

public record RetentionRunRequest(boolean dryRun, Set<String> targetCodes) {
    public RetentionRunRequest {
        targetCodes = Set.copyOf(Objects.requireNonNullElse(targetCodes, Set.of()));
        if (targetCodes.stream().anyMatch(code -> code == null || code.isBlank())) {
            throw new IllegalArgumentException("targetCodes must not contain blank values");
        }
    }
}
