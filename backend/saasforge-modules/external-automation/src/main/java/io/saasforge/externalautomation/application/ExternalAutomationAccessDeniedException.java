package io.saasforge.externalautomation.application;

import io.saasforge.error.ErrorType;

public final class ExternalAutomationAccessDeniedException extends ExternalAutomationException {

    public ExternalAutomationAccessDeniedException(String message) {
        super(ErrorType.FORBIDDEN, "EXTERNAL_AUTOMATION_ACCESS_DENIED", message);
    }
}
