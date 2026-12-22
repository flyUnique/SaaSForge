package io.saasforge.file.port;

import java.util.Arrays;
import java.util.Objects;

public record GetObjectResponse(
        String objectKey,
        String contentType,
        Long sizeBytes,
        String checksumSha256,
        byte[] content
) {
    public GetObjectResponse {
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        Objects.requireNonNull(content, "content must not be null");
        content = Arrays.copyOf(content, content.length);
        if (sizeBytes == null) {
            sizeBytes = (long) content.length;
        }
    }

    @Override
    public byte[] content() {
        return Arrays.copyOf(content, content.length);
    }
}
