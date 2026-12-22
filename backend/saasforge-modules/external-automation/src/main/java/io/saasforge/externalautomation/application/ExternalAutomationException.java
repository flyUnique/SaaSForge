package io.saasforge.externalautomation.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class ExternalAutomationException extends ApplicationException {

    public ExternalAutomationException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }
}
