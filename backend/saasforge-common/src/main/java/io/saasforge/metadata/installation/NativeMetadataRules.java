package io.saasforge.metadata.installation;

final class NativeMetadataRules {
    private NativeMetadataRules() { }

    static Long positive(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }

    static String text(String value, String name) {
        if (value == null || value.isBlank() || value.length() > 256) {
            throw new IllegalArgumentException(name + " is invalid");
        }
        return value;
    }

    static String digest(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("materialDigest is invalid");
        }
        return value;
    }
}
