package io.saasforge.scheduledtask.core.service;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class ScheduledTaskConflictException extends ApplicationException {

    public ScheduledTaskConflictException(String errorCode) {
        super(ErrorType.CONFLICT, errorCode, "scheduled task state conflict");
    }
}
