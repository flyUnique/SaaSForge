package io.saasforge.fileparsing.core.stage;

import java.time.Instant;

/** Safe stage failure that preserves whether the failed operation can be retried. */
public class FileParseStageExecutionException extends IllegalStateException {

    private final boolean retryable;
    private final Instant retryAt;

    public FileParseStageExecutionException(String message, boolean retryable) {
        this(message, retryable, null, null);
    }

    public FileParseStageExecutionException(String message, boolean retryable, Throwable cause) {
        this(message, retryable, null, cause);
    }

    public FileParseStageExecutionException(String message, boolean retryable, Instant retryAt) {
        this(message, retryable, retryAt, null);
    }

    public FileParseStageExecutionException(String message, boolean retryable, Instant retryAt, Throwable cause) {
        super(message, cause);
        if (retryAt != null && !retryable) {
            throw new IllegalArgumentException("retryAt requires a retryable failure");
        }
        this.retryable = retryable;
        this.retryAt = retryAt;
    }

    public boolean retryable() {
        return retryable;
    }

    public Instant retryAt() {
        return retryAt;
    }
}
