package io.saasforge.asynctask.core;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class AsyncJobNotFoundException extends ApplicationException {

    public AsyncJobNotFoundException(Long jobId) {
        super(ErrorType.NOT_FOUND, "NOT_FOUND", "async job not found: " + jobId);
    }
}
