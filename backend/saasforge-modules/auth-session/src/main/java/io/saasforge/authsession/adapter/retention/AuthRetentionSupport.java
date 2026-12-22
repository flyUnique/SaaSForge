package io.saasforge.authsession.adapter.retention;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCursor;

import java.util.List;
import java.util.Objects;

final class AuthRetentionSupport {

    private AuthRetentionSupport() {
    }

    static RetentionCandidateBatch batch(List<AuthRetentionCandidateRow> rows, int limit) {
        Objects.requireNonNull(rows, "rows must not be null");
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        if (rows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = rows.stream()
                .map(row -> new RetentionCandidate(row.resourceId(), RetentionAction.DELETE, row.eligibleAt()))
                .toList();
        AuthRetentionCandidateRow last = rows.getLast();
        return new RetentionCandidateBatch(
                candidates,
                new RetentionCursor(last.eligibleAt(), last.resourceId()),
                rows.size() == limit
        );
    }

    static void requireDelete(RetentionAction action, List<Long> resourceIds) {
        if (action != RetentionAction.DELETE) {
            throw new IllegalArgumentException("authentication retention only supports DELETE");
        }
        Objects.requireNonNull(resourceIds, "resourceIds must not be null");
        if (resourceIds.isEmpty()) {
            throw new IllegalArgumentException("resourceIds must not be empty");
        }
    }
}
