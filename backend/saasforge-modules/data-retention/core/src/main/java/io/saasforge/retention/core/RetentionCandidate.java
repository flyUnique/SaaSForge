package io.saasforge.retention.core;

import java.time.Instant;
import java.util.Objects;

public record RetentionCandidate(Long resourceId, RetentionAction action, Instant eligibleAt) {
    public RetentionCandidate {
        Objects.requireNonNull(resourceId, "resourceId must not be null");
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(eligibleAt, "eligibleAt must not be null");
    }
}
