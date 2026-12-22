package io.saasforge.retention.core;

import java.time.Instant;
import java.util.Objects;

public record RetentionCursor(Instant eligibleAt, Long resourceId) {
    public RetentionCursor {
        Objects.requireNonNull(eligibleAt, "eligibleAt must not be null");
        Objects.requireNonNull(resourceId, "resourceId must not be null");
    }
}
