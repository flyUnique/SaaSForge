package io.saasforge.scheduledtask.adapter.retention;

import java.time.Instant;
import java.util.Objects;

public record ScheduledTaskRetentionCandidateRow(Long resourceId, Instant eligibleAt) {
    public ScheduledTaskRetentionCandidateRow {
        Objects.requireNonNull(resourceId, "resourceId must not be null");
        Objects.requireNonNull(eligibleAt, "eligibleAt must not be null");
    }
}
