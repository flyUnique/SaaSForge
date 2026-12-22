package io.saasforge.scheduledtask.core.service;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class ScheduledTaskNotFoundException extends ApplicationException {

    public ScheduledTaskNotFoundException(String errorCode) {
        super(ErrorType.NOT_FOUND, errorCode, "scheduled task resource not found");
    }
}
