package io.saasforge.fileparsing.application.scheduling;

import java.time.Instant;
import java.util.Objects;

/** Admission rejection is neither a content failure nor a dispatched provider attempt. */
public final class FileParseResourceWait extends RuntimeException {
    private final Instant nextRunAt;
    public FileParseResourceWait(Instant nextRunAt) {
        super("FILE_PARSE_RESOURCE_WAIT");
        this.nextRunAt = Objects.requireNonNull(nextRunAt);
    }
    /** Converging siblings can outlive a retry time. The pipeline still enforces its original deadline. */
    public FileParseResourceWait withFutureRetry(Instant now) {
        if (nextRunAt.isAfter(now)) return this;
        var normalized = new FileParseResourceWait(now.plusSeconds(1));
        normalized.addSuppressed(this);
        return normalized;
    }
    public Instant nextRunAt() { return nextRunAt; }
}
