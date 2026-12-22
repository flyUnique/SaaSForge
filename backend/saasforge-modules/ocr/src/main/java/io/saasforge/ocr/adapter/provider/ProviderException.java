package io.saasforge.ocr.adapter.provider;

public class ProviderException extends RuntimeException {

    private static final java.util.regex.Pattern HTTP_STATUS =
            java.util.regex.Pattern.compile("(?:[A-Z][A-Z0-9_]{0,63}_)?HTTP_([1-5][0-9]{2})");

    private final boolean retryable;
    private final boolean outcomeKnown;
    private final String errorCode;

    public ProviderException(String errorCode, String message, boolean retryable) {
        this(errorCode,message,retryable,false);
    }

    /** True only when the adapter has a definite completed response, never inferred from retryability. */
    public ProviderException(String errorCode, String message, boolean retryable, boolean outcomeKnown) {
        super(message);
        this.errorCode = errorCode;
        this.retryable = retryable;
        this.outcomeKnown = outcomeKnown;
    }

    public boolean retryable() { return retryable; }
    public boolean outcomeKnown() { return outcomeKnown; }

    public String errorCode() { return errorCode; }

    /** Only a bounded numeric transport status is suitable for diagnostics; error text stays private. */
    public Integer httpStatus() {
        if (errorCode == null) return null;
        var match = HTTP_STATUS.matcher(errorCode);
        return match.matches() ? Integer.valueOf(match.group(1)) : null;
    }
}
