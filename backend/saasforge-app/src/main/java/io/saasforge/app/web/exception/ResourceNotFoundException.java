package io.saasforge.app.web.exception;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class ResourceNotFoundException extends ApplicationException {

    public ResourceNotFoundException(String message) {
        super(ErrorType.NOT_FOUND, "NOT_FOUND", message);
    }
}
