package io.saasforge.file.application;

import io.saasforge.error.ErrorType;

public class FileValidationException extends FileException {

    public FileValidationException(String message) {
        super(ErrorType.BAD_REQUEST, "FILE_VALIDATION_ERROR", message);
    }
}
