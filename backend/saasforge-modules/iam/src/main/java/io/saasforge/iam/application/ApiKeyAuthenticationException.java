package io.saasforge.iam.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class ApiKeyAuthenticationException extends ApplicationException {

    public ApiKeyAuthenticationException(String errorCode, String message) {
        super(ErrorType.UNAUTHORIZED, errorCode, message);
    }

    public static ApiKeyAuthenticationException failed() {
        return new ApiKeyAuthenticationException("API_KEY_AUTH_FAILED", "invalid api key");
    }

    public static ApiKeyAuthenticationException disabled() {
        return new ApiKeyAuthenticationException("API_KEY_DISABLED", "api key is disabled");
    }

    public static ApiKeyAuthenticationException expired() {
        return new ApiKeyAuthenticationException("API_KEY_EXPIRED", "api key is expired");
    }
}
