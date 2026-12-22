package io.saasforge.fileparsing.port;

public record StoredFileParseArtifact(
        String fileCode,
        String safeFilename,
        String contentType,
        long sizeBytes,
        String checksumSha256
) {

    public StoredFileParseArtifact {
        fileCode = requireText(fileCode, "fileCode");
        safeFilename = requireText(safeFilename, "safeFilename");
        contentType = requireText(contentType, "contentType");
        checksumSha256 = requireText(checksumSha256, "checksumSha256");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
