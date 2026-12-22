package io.saasforge.fileparsing.port;

public record FileParseSourceInputDescriptor(
        String fileCode,
        String safeFilename,
        String contentType,
        long sizeBytes,
        String checksumSha256
) {

    public FileParseSourceInputDescriptor {
        fileCode = requireText(fileCode, "fileCode must not be blank");
        safeFilename = requireText(safeFilename, "safeFilename must not be blank");
        contentType = requireText(contentType, "contentType must not be blank");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        checksumSha256 = requireDigest(checksumSha256);
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    private static String requireDigest(String value) {
        String digest = requireText(value, "checksumSha256 must not be blank");
        if (!digest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("checksumSha256 must be 64 lowercase hex characters");
        }
        return digest;
    }
}
