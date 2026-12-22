package io.saasforge.fileparsing.port;

import java.util.Arrays;

public record FileParseSourceInputContent(
        String fileCode,
        String safeFilename,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        byte[] bytes
) {

    public FileParseSourceInputContent {
        fileCode = requireText(fileCode, "fileCode");
        safeFilename = requireText(safeFilename, "safeFilename");
        contentType = requireText(contentType, "contentType");
        checksumSha256 = requireText(checksumSha256, "checksumSha256");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        bytes = Arrays.copyOf(requireBytes(bytes), bytes.length);
    }

    @Override
    public byte[] bytes() {
        return Arrays.copyOf(bytes, bytes.length);
    }

    private static byte[] requireBytes(byte[] value) {
        if (value == null) {
            throw new IllegalArgumentException("bytes must not be null");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
