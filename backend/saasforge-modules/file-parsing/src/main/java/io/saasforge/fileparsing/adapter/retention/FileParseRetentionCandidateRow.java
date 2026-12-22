package io.saasforge.fileparsing.adapter.retention;

import java.time.Instant;
import java.util.Objects;

public record FileParseRetentionCandidateRow(Long requestId, Instant terminalAt) {

    public FileParseRetentionCandidateRow {
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(terminalAt, "terminalAt must not be null");
    }
}
