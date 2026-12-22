package io.saasforge.authsession.adapter.retention;

import java.time.Instant;
import java.util.Objects;

public record AuthRetentionCandidateRow(Long resourceId, Instant eligibleAt) {
    public AuthRetentionCandidateRow {
        Objects.requireNonNull(resourceId, "resourceId must not be null");
        Objects.requireNonNull(eligibleAt, "eligibleAt must not be null");
    }
}
