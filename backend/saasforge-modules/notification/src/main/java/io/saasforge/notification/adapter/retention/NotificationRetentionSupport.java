package io.saasforge.notification.adapter.retention;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCursor;

import java.util.List;
import java.util.Objects;

final class NotificationRetentionSupport {

    private NotificationRetentionSupport() {
    }

    static RetentionCandidateBatch batch(
            List<NotificationRetentionCandidateRow> rows,
            RetentionAction action,
            int limit
    ) {
        List<NotificationRetentionCandidateRow> requiredRows = Objects.requireNonNull(rows, "rows must not be null");
        Objects.requireNonNull(action, "action must not be null");
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        if (requiredRows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = requiredRows.stream()
                .map(row -> new RetentionCandidate(row.resourceId(), action, row.eligibleAt()))
                .toList();
        NotificationRetentionCandidateRow last = requiredRows.getLast();
        return new RetentionCandidateBatch(
                candidates,
                new RetentionCursor(last.eligibleAt(), last.resourceId()),
                requiredRows.size() == limit
        );
    }

    static void requireAction(
            RetentionAction actual,
            RetentionAction expected,
            List<Long> resourceIds
    ) {
        if (actual != expected) {
            throw new IllegalArgumentException("retention action must be " + expected);
        }
        if (resourceIds == null || resourceIds.isEmpty()) {
            throw new IllegalArgumentException("resourceIds must not be empty");
        }
    }
}
