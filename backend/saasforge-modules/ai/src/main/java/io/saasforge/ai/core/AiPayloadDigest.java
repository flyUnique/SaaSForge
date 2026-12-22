package io.saasforge.ai.core;

public record AiPayloadDigest(String digest) {

    public AiPayloadDigest {
        digest = requireDigest(digest);
    }

    private static String requireDigest(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("digest must not be blank");
        }
        String normalized = value.trim().toLowerCase(java.util.Locale.ROOT);
        if (!normalized.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("digest must be a lowercase sha-256 hex value");
        }
        return normalized;
    }
}
