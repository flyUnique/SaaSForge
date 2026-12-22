package io.saasforge.file.port;

public record ObjectMetadata(
        String objectKey,
        String contentType,
        Long sizeBytes,
        String checksumSha256
) {
}
