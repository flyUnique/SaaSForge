package io.saasforge.fileparsing.application.query;

import java.time.Instant;
import java.util.Objects;

public record FileParseIssueView(
        Long issueId,
        Long stageReceiptId,
        Long groupId,
        Long candidateItemId,
        Long artifactId,
        String issueCode,
        String severity,
        boolean blocking,
        boolean retryable,
        String safeMessage,
        Instant raisedAt
) {

    public FileParseIssueView {
        issueId = Objects.requireNonNull(issueId, "issueId must not be null");
        issueCode = requireText(issueCode, "issueCode");
        severity = requireText(severity, "severity");
        safeMessage = requireText(safeMessage, "safeMessage");
        raisedAt = Objects.requireNonNull(raisedAt, "raisedAt must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
