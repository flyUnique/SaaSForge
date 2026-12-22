package io.saasforge.file.application;

import io.saasforge.error.ErrorType;

public class FileStorageException extends FileException {

    public FileStorageException(String message, Throwable cause) {
        super(ErrorType.INTERNAL, "FILE_STORAGE_ERROR", message, cause);
    }
}
