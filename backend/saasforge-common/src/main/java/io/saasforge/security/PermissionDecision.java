package io.saasforge.security;

public final class PermissionDecision {

    private final boolean allowed;
    private final String errorCode;
    private final String message;

    private PermissionDecision(boolean allowed, String errorCode, String message) {
        this.allowed = allowed;
        this.errorCode = errorCode;
        this.message = message;
    }

    public static PermissionDecision allowed() {
        return new PermissionDecision(true, null, null);
    }

    public static PermissionDecision denied(String errorCode, String message) {
        if (errorCode == null || errorCode.isBlank()) {
            throw new IllegalArgumentException("errorCode must not be blank");
        }
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
        return new PermissionDecision(false, errorCode, message);
    }

    public boolean isAllowed() {
        return allowed;
    }

    public String errorCode() {
        return errorCode;
    }

    public String message() {
        return message;
    }
}
