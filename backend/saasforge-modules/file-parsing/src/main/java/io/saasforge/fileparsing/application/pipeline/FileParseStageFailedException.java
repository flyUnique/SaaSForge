package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;

import java.time.Instant;

public class FileParseStageFailedException extends FileParseStageExecutionException {

    public FileParseStageFailedException(String message) {
        this(message, false, (Throwable) null);
    }

    public FileParseStageFailedException(String message, boolean retryable) {
        this(message, retryable, (Throwable) null);
    }

    public FileParseStageFailedException(String message, boolean retryable, Instant retryAt) {
        super(message, retryable, retryAt);
    }

    public FileParseStageFailedException(String message, Throwable cause) {
        this(message, false, cause);
    }

    public FileParseStageFailedException(String message, boolean retryable, Throwable cause) {
        super(message, retryable, cause);
    }

    public FileParseStageFailedException(String message, boolean retryable, Instant retryAt, Throwable cause) {
        super(message, retryable, retryAt, cause);
    }
}
