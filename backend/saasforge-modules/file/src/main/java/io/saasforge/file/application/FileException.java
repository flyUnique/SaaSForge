package io.saasforge.file.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class FileException extends ApplicationException {

    public FileException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    public FileException(ErrorType errorType, String errorCode, String message, Throwable cause) {
        super(errorType, errorCode, message, cause);
    }
}
