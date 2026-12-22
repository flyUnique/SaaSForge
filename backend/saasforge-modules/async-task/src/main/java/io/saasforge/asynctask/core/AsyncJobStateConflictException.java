package io.saasforge.asynctask.core;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class AsyncJobStateConflictException extends ApplicationException {

    private AsyncJobStateConflictException(String errorCode, String message, Throwable cause) {
        super(ErrorType.CONFLICT, errorCode, message, cause);
    }

    public static AsyncJobStateConflictException retry(Long jobId, IllegalStateException cause) {
        return new AsyncJobStateConflictException(
                "ASYNC_JOB_RETRY_CONFLICT",
                "async job cannot be retried in its current state: " + jobId,
                cause
        );
    }

    public static AsyncJobStateConflictException cancel(Long jobId, IllegalStateException cause) {
        return new AsyncJobStateConflictException(
                "ASYNC_JOB_CANCEL_CONFLICT",
                "async job cannot be cancelled in its current state: " + jobId,
                cause
        );
    }
}
