package io.saasforge.esign.adapter.provider.esignbao;

import java.util.Objects;

public record EsignbaoDownloadedFileResult(String contentType, byte[] content) {

    public EsignbaoDownloadedFileResult {
        if (contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("contentType must not be blank");
        }
        content = Objects.requireNonNull(content, "content must not be null").clone();
    }

    @Override
    public byte[] content() {
        return content.clone();
    }

    @Override
    public String toString() {
        return "EsignbaoDownloadedFileResult[contentType=" + contentType + ", content=<redacted>]";
    }
}
