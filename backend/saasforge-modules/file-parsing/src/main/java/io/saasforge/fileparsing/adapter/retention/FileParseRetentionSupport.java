package io.saasforge.fileparsing.adapter.retention;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCursor;

import java.util.List;
import java.util.Objects;

final class FileParseRetentionSupport {

    private FileParseRetentionSupport() {
    }

    static RetentionCandidateBatch batch(
            List<FileParseRetentionCandidateRow> rows,
            RetentionAction action,
            int limit
    ) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<FileParseRetentionCandidateRow> requiredRows =
                List.copyOf(Objects.requireNonNull(rows, "rows must not be null"));
        if (requiredRows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = requiredRows.stream()
                .map(row -> new RetentionCandidate(row.requestId(), action, row.terminalAt()))
                .toList();
        FileParseRetentionCandidateRow last = requiredRows.getLast();
        return new RetentionCandidateBatch(
                candidates,
                new RetentionCursor(last.terminalAt(), last.requestId()),
                requiredRows.size() == limit
        );
    }

    static List<Long> requireResourceIds(
            RetentionAction actual,
            RetentionAction expected,
            List<Long> resourceIds,
            String targetCode
    ) {
        if (actual != expected) {
            throw new IllegalArgumentException("retention action does not match " + targetCode + " target");
        }
        List<Long> ids = List.copyOf(Objects.requireNonNull(resourceIds, "resourceIds must not be null"));
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("resourceIds must not be empty");
        }
        return ids.stream().distinct().toList();
    }

    static long cappedRequestCount(List<Long> requestIds, long affectedRows) {
        return Math.min(requestIds.stream().distinct().count(), affectedRows);
    }
}
