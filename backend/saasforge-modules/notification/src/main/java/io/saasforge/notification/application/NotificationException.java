package io.saasforge.notification.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class NotificationException extends ApplicationException {

    public NotificationException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }
}
