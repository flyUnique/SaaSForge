package io.saasforge.file.application;

/** The original native write crossed its dispatch boundary without a confirmed outcome. */
public final class FileStorageWriteUnknownException extends FileStorageException {
    public FileStorageWriteUnknownException() {
        super("Storage write outcome is unknown", null);
    }
}
