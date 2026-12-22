package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.security.SecurityContext;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Objects;

public record CreateFileParseSourceInputCommand(
        SecurityContext context,
        FileParseSourceBinding sourceBinding,
        String safeFilename,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        String idempotencyKey,
        byte[] bytes
) {

    public CreateFileParseSourceInputCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        sourceBinding = Objects.requireNonNull(sourceBinding, "sourceBinding must not be null");
        safeFilename = requireText(safeFilename, "safeFilename");
        contentType = requireText(contentType, "contentType");
        checksumSha256 = requireText(checksumSha256, "checksumSha256");
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative");
        }
        bytes = Arrays.copyOf(requireBytes(bytes), bytes.length);
    }

    @Override
    public byte[] bytes() {
        return Arrays.copyOf(bytes, bytes.length);
    }

    public InputStream inputStream() {
        return new ByteArrayInputStream(bytes());
    }

    private static byte[] requireBytes(byte[] value) {
        if (value == null) {
            throw new IllegalArgumentException("bytes must not be null");
        }
        return value;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
