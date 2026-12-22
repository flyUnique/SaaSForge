package io.saasforge.ocr.application;

public final class OcrCapabilityException extends RuntimeException {

    private final String errorCode;
    private final boolean retryable;
    private final boolean outcomeKnown;

    public OcrCapabilityException(String errorCode, String message, boolean retryable) {
        this(errorCode,message,retryable,false);
    }

    /** True only when the adapter has a definite completed response, never inferred from retryability. */
    public OcrCapabilityException(String errorCode, String message, boolean retryable, boolean outcomeKnown) {
        super(message);
        this.errorCode = errorCode;
        this.retryable = retryable;
        this.outcomeKnown = outcomeKnown;
    }

    public boolean outcomeKnown() { return outcomeKnown; }

    public String errorCode() {
        return errorCode;
    }

    public boolean retryable() {
        return retryable;
    }
}
