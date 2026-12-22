package io.saasforge.fileparsing.core.business;

public record FileParseSourceBinding(String bizType, String bizId, String bizRole) {

    public FileParseSourceBinding {
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(bizRole, "bizRole must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
    }
}
