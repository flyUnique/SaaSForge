package io.saasforge.bi.domain.version;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record BiValidationResult(
        boolean valid,
        String validatedDigest,
        List<BiValidationIssue> issues,
        Instant validatedAt
) {

    public BiValidationResult {
        Objects.requireNonNull(validatedDigest, "validatedDigest must not be null");
        BiContractSupport.requireDigest(validatedDigest, "validatedDigest");
        Objects.requireNonNull(validatedAt, "validatedAt must not be null");
        issues = List.copyOf(Objects.requireNonNull(issues, "issues"));
        if (issues.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("issues must not contain null");
        }
        if (valid && !issues.isEmpty()) {
            throw new IllegalArgumentException("valid result must not contain issues");
        }
        if (!valid && issues.isEmpty()) {
            throw new IllegalArgumentException("invalid result requires at least one issue");
        }
    }
}
