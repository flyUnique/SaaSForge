package io.saasforge.httpclient.core.service;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class HttpProfileConflictException extends ApplicationException {

    public HttpProfileConflictException(String errorCode) {
        super(ErrorType.CONFLICT, errorCode, "http profile state conflict");
    }
}
