package io.saasforge.httpclient.core.service;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class HttpProfileNotFoundException extends ApplicationException {

    public HttpProfileNotFoundException(String errorCode) {
        super(ErrorType.NOT_FOUND, errorCode, "http profile resource not found");
    }
}
