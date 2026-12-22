package io.saasforge.dataexchange.application.spreadsheet;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public record GeneratedSpreadsheet(
        Path path,
        String filename,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        long rowCount
) implements AutoCloseable {

    public GeneratedSpreadsheet {
        if (path == null) {
            throw new IllegalArgumentException("path must not be null");
        }
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("filename must not be blank");
        }
        if (contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("contentType must not be blank");
        }
        if (sizeBytes < 0 || rowCount < 0) {
            throw new IllegalArgumentException("sizeBytes and rowCount must be non-negative");
        }
        if (checksumSha256 == null || checksumSha256.isBlank()) {
            throw new IllegalArgumentException("checksumSha256 must not be blank");
        }
    }

    @Override
    public void close() throws IOException {
        Files.deleteIfExists(path);
    }
}
