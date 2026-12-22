package io.saasforge.ai.adapter.provider;

public class ProviderException extends RuntimeException {

    private final String code;
    private final boolean retryable;
    private final boolean outcomeKnown;

    public ProviderException(String code, String message, boolean retryable) {
        this(code,message,retryable,false);
    }

    /** Explicit adapter evidence of a definite completed response; retryability alone is insufficient. */
    public ProviderException(String code,String message,boolean retryable,boolean outcomeKnown) {
        super(message);
        this.code=requireCode(code);this.retryable=retryable;this.outcomeKnown=outcomeKnown;
    }

    public ProviderException(String code, String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.code = requireCode(code);
        this.retryable = retryable;
        this.outcomeKnown = false;
    }

    public boolean outcomeKnown() { return outcomeKnown; }

    public String code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }

    private static String requireCode(String code) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
        return code;
    }
}
