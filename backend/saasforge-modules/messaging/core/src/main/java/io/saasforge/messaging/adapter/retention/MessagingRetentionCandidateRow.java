package io.saasforge.messaging.adapter.retention;

import java.time.Instant;
import java.util.Objects;

public record MessagingRetentionCandidateRow(Long resourceId, Instant eligibleAt) {
    public MessagingRetentionCandidateRow {
        Objects.requireNonNull(resourceId, "resourceId must not be null");
        Objects.requireNonNull(eligibleAt, "eligibleAt must not be null");
    }
}
