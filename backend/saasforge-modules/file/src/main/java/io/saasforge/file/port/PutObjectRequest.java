package io.saasforge.file.port;

import java.io.InputStream;

public record PutObjectRequest(
        String fileCode,
        String objectKey,
        String contentType,
        Long sizeBytes,
        String checksumSha256,
        InputStream inputStream
) {
}
