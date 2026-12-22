package io.saasforge.externalautomation.adapter.retention;

import java.time.Instant;
import java.util.Objects;

public record ExternalAuthChallengeRetentionRow(Long resourceId, Long sourceAppId, Instant eligibleAt) {
    public ExternalAuthChallengeRetentionRow {
        if (sourceAppId == null || sourceAppId <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
        Objects.requireNonNull(resourceId, "resourceId must not be null");
        Objects.requireNonNull(eligibleAt, "eligibleAt must not be null");
    }
}
