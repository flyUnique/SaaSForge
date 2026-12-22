package io.saasforge.file.application;

import io.saasforge.error.ErrorType;

public class FileAccessDeniedException extends FileException {

    public FileAccessDeniedException(String message) {
        super(ErrorType.FORBIDDEN, "FILE_ACCESS_DENIED", message);
    }
}
