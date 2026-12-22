package io.saasforge.reporting.application.export;

import java.util.Objects;

public record RenderArtifactResult(byte[] content, String contentType, String payloadDigest) {
    public RenderArtifactResult {
        content = Objects.requireNonNull(content, "content").clone();
        if (content.length == 0) throw new IllegalArgumentException("content must not be empty");
        contentType = requireText(contentType, "contentType");
        payloadDigest = requireText(payloadDigest, "payloadDigest");
    }

    @Override public byte[] content() { return content.clone(); }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value;
    }
}
