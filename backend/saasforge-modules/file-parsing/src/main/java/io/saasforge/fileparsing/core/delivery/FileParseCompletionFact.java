package io.saasforge.fileparsing.core.delivery;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import java.time.Instant;
import java.util.Objects;

/** Immutable safe completion fact; authorization identities come from persisted execution scope. */
public record FileParseCompletionFact(FileParseExecutionScope scope, Kind kind, Long resultId,
        Long candidateItemId, Long reviewId, String resultDigest, String status, Instant occurredAt,
        String executionReference, String traceId) {
    public enum Kind {
        CANDIDATE_READY("file-parsing.candidate-ready"),
        PARSING_FAILED("file-parsing.parsing-failed"),
        ADOPTED("file-parsing.adopted");
        private final String eventType;
        Kind(String eventType) { this.eventType = eventType; }
        public String eventType() { return eventType; }
        public static Kind fromEventType(String type) {
            for (Kind kind : values()) { if (kind.eventType.equals(type)) { return kind; } }
            throw new IllegalArgumentException("unsupported file parse completion event");
        }
    }
    public FileParseCompletionFact {
        Objects.requireNonNull(scope, "scope is required");
        Objects.requireNonNull(kind, "kind is required");
        positiveIfPresent(resultId); positiveIfPresent(candidateItemId); positiveIfPresent(reviewId);
        if (kind != Kind.PARSING_FAILED && (resultId == null || candidateItemId == null)) {
            throw new IllegalArgumentException("successful completion requires result and candidate identity");
        }
        if (kind == Kind.ADOPTED && reviewId == null) {
            throw new IllegalArgumentException("adoption requires review identity");
        }
        if ((kind != Kind.PARSING_FAILED || resultDigest != null)
                && (resultDigest == null || !resultDigest.matches("[a-fA-F0-9]{64}"))) {
            throw new IllegalArgumentException("completion requires SHA256 result digest");
        }
        if (status == null || !status.matches("[A-Z][A-Z0-9_]{0,63}")) {
            throw new IllegalArgumentException("invalid completion status");
        }
        Objects.requireNonNull(occurredAt, "occurredAt is required");
        requireSafeReference(executionReference);
        if (traceId != null) { requireSafeReference(traceId); }
    }
    public static String requireSafeReference(String value) {
        if (value == null || !value.matches("[A-Za-z0-9][A-Za-z0-9:._-]{0,159}")) {
            throw new IllegalArgumentException("invalid completion reference");
        }
        return value;
    }
    private static void positiveIfPresent(Long value) {
        if (value != null && value < 1) { throw new IllegalArgumentException("completion identity must be positive"); }
    }
}
