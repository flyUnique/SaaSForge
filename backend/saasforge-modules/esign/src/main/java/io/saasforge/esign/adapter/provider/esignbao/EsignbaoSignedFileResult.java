package io.saasforge.esign.adapter.provider.esignbao;

import java.util.Objects;

public record EsignbaoSignedFileResult(String filename, String contentType, byte[] content) {
    public EsignbaoSignedFileResult {
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        content = Objects.requireNonNull(content, "content must not be null").clone();
        if (content.length == 0) {
            throw new IllegalArgumentException("content must not be empty");
        }
    }

    @Override
    public byte[] content() {
        return content.clone();
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
