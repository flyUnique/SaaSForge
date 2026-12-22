package io.saasforge.managedfunction.application;

public final class ManagedFunctionSessionControlException extends RuntimeException {

    private final String errorCode;
    private final boolean retryable;

    public ManagedFunctionSessionControlException(String errorCode, boolean retryable, Throwable cause) {
        super("managed function session control operation failed: " + errorCode, cause);
        if (errorCode == null || errorCode.isBlank()) {
            throw new IllegalArgumentException("errorCode is required");
        }
        this.errorCode = errorCode;
        this.retryable = retryable;
    }

    public String errorCode() {
        return errorCode;
    }

    public boolean retryable() {
        return retryable;
    }
}
