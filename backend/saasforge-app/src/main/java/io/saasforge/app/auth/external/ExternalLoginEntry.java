package io.saasforge.app.auth.external;

public record ExternalLoginEntry(String code, String displayName, String tenantCode) {
    public ExternalLoginEntry {
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("External login entry label is required");
        }
        if (code != null && (code.isBlank() || code.length() > 128)) {
            throw new IllegalArgumentException("External login entry code is invalid");
        }
        if (tenantCode != null && (tenantCode.isBlank() || tenantCode.length() > 100)) {
            throw new IllegalArgumentException("External login entry tenant code is invalid");
        }
    }
}
