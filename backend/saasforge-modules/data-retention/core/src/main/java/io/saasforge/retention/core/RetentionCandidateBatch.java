package io.saasforge.retention.core;

import java.util.List;
import java.util.Objects;

public record RetentionCandidateBatch(
        List<RetentionCandidate> candidates,
        RetentionCursor nextCursor,
        boolean hasMore
) {
    public RetentionCandidateBatch {
        candidates = List.copyOf(Objects.requireNonNull(candidates, "candidates must not be null"));
        if (hasMore && nextCursor == null) {
            throw new IllegalArgumentException("nextCursor is required when hasMore is true");
        }
    }

    public static RetentionCandidateBatch empty() {
        return new RetentionCandidateBatch(List.of(), null, false);
    }
}
