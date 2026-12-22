package io.saasforge.iam.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class IamAuthenticationException extends ApplicationException {

    public IamAuthenticationException(String message) {
        super(ErrorType.UNAUTHORIZED, "AUTH_UNAUTHORIZED", message);
    }

    public IamAuthenticationException(String message, Throwable cause) {
        super(ErrorType.UNAUTHORIZED, "AUTH_UNAUTHORIZED", message, cause);
    }
}
