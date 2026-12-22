package io.saasforge.app.auth.token;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class AuthTokenException extends ApplicationException {

    public AuthTokenException(String message) {
        super(ErrorType.UNAUTHORIZED, "AUTH_UNAUTHORIZED", message);
    }

    public AuthTokenException(String message, Throwable cause) {
        super(ErrorType.UNAUTHORIZED, "AUTH_UNAUTHORIZED", message, cause);
    }
}
