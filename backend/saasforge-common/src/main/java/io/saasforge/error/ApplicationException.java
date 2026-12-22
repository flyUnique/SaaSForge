package io.saasforge.error;

import java.util.Map;
import java.util.Objects;

public class ApplicationException extends RuntimeException {

    private final ErrorType errorType;
    private final String errorCode;
    private final Map<String, Object> details;

    public ApplicationException(ErrorType errorType, String errorCode, String message) {
        this(errorType, errorCode, message, Map.of(), null);
    }

    public ApplicationException(
            ErrorType errorType,
            String errorCode,
            String message,
            Map<String, Object> details
    ) {
        this(errorType, errorCode, message, details, null);
    }

    public ApplicationException(ErrorType errorType, String errorCode, String message, Throwable cause) {
        this(errorType, errorCode, message, Map.of(), cause);
    }

    private ApplicationException(
            ErrorType errorType,
            String errorCode,
            String message,
            Map<String, Object> details,
            Throwable cause
    ) {
        this(errorType, errorCode, message, details, cause, true, true);
    }

    protected ApplicationException(
            ErrorType errorType,
            String errorCode,
            String message,
            Map<String, Object> details,
            Throwable cause,
            boolean enableSuppression,
            boolean writableStackTrace
    ) {
        super(requireText(message, "message"), cause, enableSuppression, writableStackTrace);
        this.errorType = Objects.requireNonNull(errorType, "errorType must not be null");
        this.errorCode = requireText(errorCode, "errorCode");
        this.details = Map.copyOf(Objects.requireNonNull(details, "details must not be null"));
    }

    public ErrorType errorType() {
        return errorType;
    }

    public String errorCode() {
        return errorCode;
    }

    public Map<String, Object> details() {
        return details;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
