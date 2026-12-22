package io.saasforge.asynctask.adapter.retention;

import java.time.Instant;
import java.util.Objects;

public record AsyncJobRetentionCandidateRow(Long resourceId, Instant eligibleAt) {
    public AsyncJobRetentionCandidateRow {
        Objects.requireNonNull(resourceId, "resourceId must not be null");
        Objects.requireNonNull(eligibleAt, "eligibleAt must not be null");
    }
}
