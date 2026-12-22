package io.saasforge.file.application;

public record ExpectedFileBinding(String bizType, String bizId, String bizRole) {

    public ExpectedFileBinding {
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(bizRole, "bizRole must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
