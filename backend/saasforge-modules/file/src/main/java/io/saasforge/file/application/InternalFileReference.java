package io.saasforge.file.application;

import java.util.Objects;

public record InternalFileReference(
        Format format,
        String fileCode,
        Long fileId
) {

    public enum Format {
        FILE_CODE,
        FILE_ID
    }

    public InternalFileReference {
        Objects.requireNonNull(format, "format must not be null");
        if (format == Format.FILE_CODE) {
            requireText(fileCode, "fileCode must not be blank");
            fileId = null;
        } else {
            Objects.requireNonNull(fileId, "fileId must not be null");
            if (fileId <= 0) {
                throw new IllegalArgumentException("fileId must be positive");
            }
            fileCode = null;
        }
    }

    public static InternalFileReference fileCode(String fileCode) {
        return new InternalFileReference(Format.FILE_CODE, fileCode, null);
    }

    public static InternalFileReference fileId(Long fileId) {
        return new InternalFileReference(Format.FILE_ID, null, fileId);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
