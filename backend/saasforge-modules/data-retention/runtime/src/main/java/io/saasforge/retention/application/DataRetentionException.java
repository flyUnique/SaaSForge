package io.saasforge.retention.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class DataRetentionException extends ApplicationException {

    public DataRetentionException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    public DataRetentionException(ErrorType errorType, String errorCode, String message, Throwable cause) {
        super(errorType, errorCode, message, cause);
    }

    public static DataRetentionException holdNotFound() {
        return new DataRetentionException(
                ErrorType.NOT_FOUND,
                "DATA_RETENTION_HOLD_NOT_FOUND",
                "Data retention hold was not found"
        );
    }

    public static DataRetentionException holdExists(Throwable cause) {
        return new DataRetentionException(
                ErrorType.CONFLICT,
                "DATA_RETENTION_HOLD_EXISTS",
                "An active data retention hold already exists for this target",
                cause
        );
    }

    public static DataRetentionException invalidHoldUntil() {
        return new DataRetentionException(
                ErrorType.BAD_REQUEST,
                "DATA_RETENTION_HOLD_UNTIL_INVALID",
                "holdUntil must be later than the current time"
        );
    }

    public static DataRetentionException unknownTarget(String targetCode) {
        return new DataRetentionException(
                ErrorType.BAD_REQUEST,
                "DATA_RETENTION_TARGET_UNKNOWN",
                "Unknown data retention target: " + targetCode
        );
    }

    public static DataRetentionException platformOnly() {
        return new DataRetentionException(
                ErrorType.FORBIDDEN,
                "DATA_RETENTION_PLATFORM_ONLY",
                "Data retention operations are restricted to the platform tenant"
        );
    }

    public static DataRetentionException accessDenied() {
        return new DataRetentionException(ErrorType.FORBIDDEN, "DATA_RETENTION_ACCESS_DENIED",
                "Data retention management requires an authorized platform system user");
    }
}
