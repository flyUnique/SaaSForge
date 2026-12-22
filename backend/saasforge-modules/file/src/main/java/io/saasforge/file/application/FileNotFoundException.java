package io.saasforge.file.application;

import io.saasforge.error.ErrorType;

public class FileNotFoundException extends FileException {

    public FileNotFoundException(String fileCode) {
        super(ErrorType.NOT_FOUND, "FILE_NOT_FOUND", "file not found: " + fileCode);
    }
}
