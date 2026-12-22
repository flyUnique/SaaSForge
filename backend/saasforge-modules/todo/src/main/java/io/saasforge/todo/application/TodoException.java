package io.saasforge.todo.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class TodoException extends ApplicationException {

    public TodoException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }
}
