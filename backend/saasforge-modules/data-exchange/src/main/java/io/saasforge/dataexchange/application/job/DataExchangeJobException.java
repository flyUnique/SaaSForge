package io.saasforge.dataexchange.application.job;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class DataExchangeJobException extends ApplicationException {

    private final boolean retryable;

    private DataExchangeJobException(
            ErrorType errorType,
            String errorCode,
            String message,
            boolean retryable,
            Throwable cause
    ) {
        super(errorType, errorCode, message, cause);
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }

    public static DataExchangeJobException forbidden(String permissionCode) {
        return permanent(
                ErrorType.FORBIDDEN,
                "EXCHANGE_JOB_FORBIDDEN",
                "missing data-exchange permission: " + permissionCode
        );
    }

    public static DataExchangeJobException notFound(String resourceName, Long id) {
        return permanent(
                ErrorType.NOT_FOUND,
                "EXCHANGE_JOB_CONFIGURATION_NOT_FOUND",
                resourceName + " not found: " + id
        );
    }

    public static DataExchangeJobException badRequest(String errorCode, String message) {
        return permanent(ErrorType.BAD_REQUEST, errorCode, message);
    }

    public static DataExchangeJobException permanent(String errorCode, String message) {
        return permanent(ErrorType.BUSINESS, errorCode, message);
    }

    public static DataExchangeJobException permanent(ErrorType errorType, String errorCode, String message) {
        return new DataExchangeJobException(errorType, errorCode, message, false, null);
    }

    public static DataExchangeJobException retryable(String errorCode, String message, Throwable cause) {
        return new DataExchangeJobException(ErrorType.INTERNAL, errorCode, message, true, cause);
    }
}
