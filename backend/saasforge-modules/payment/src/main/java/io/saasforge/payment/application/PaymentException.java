package io.saasforge.payment.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class PaymentException extends ApplicationException {
    public static final String PROVIDER_RESULT_UNKNOWN = "PAYMENT_PROVIDER_RESULT_UNKNOWN";

    public PaymentException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    public PaymentException(ErrorType errorType, String errorCode, String message, Throwable cause) {
        super(errorType, errorCode, message, cause);
    }

    public static PaymentException notFound() {
        return new PaymentException(ErrorType.NOT_FOUND, "PAYMENT_NOT_FOUND", "payment not found");
    }

    public static PaymentException channelUnavailable() {
        return new PaymentException(ErrorType.BUSINESS, "PAYMENT_CHANNEL_UNAVAILABLE", "payment channel is unavailable");
    }

    public static PaymentException providerResultUnknown() {
        return new PaymentException(ErrorType.CONFLICT, PROVIDER_RESULT_UNKNOWN, "payment provider result is unknown");
    }

    public static PaymentException channelOperationUnsupported() {
        return new PaymentException(
                ErrorType.BUSINESS,
                "PAYMENT_CHANNEL_OPERATION_UNSUPPORTED",
                "payment channel operation is unsupported"
        );
    }

    public static PaymentException idempotencyConflict() {
        return new PaymentException(
                ErrorType.CONFLICT,
                "PAYMENT_IDEMPOTENCY_CONFLICT",
                "payment idempotency record was not found after an insert conflict"
        );
    }

    public static PaymentException notificationInvalid() {
        return new PaymentException(ErrorType.BAD_REQUEST, "PAYMENT_NOTIFICATION_INVALID", "payment notification is invalid");
    }

    public static PaymentException notificationHeaderMissing() {
        return new PaymentException(
                ErrorType.BAD_REQUEST,
                "PAYMENT_NOTIFICATION_HEADER_MISSING",
                "payment notification header is missing"
        );
    }

    public static PaymentException notificationAmountMismatch() {
        return new PaymentException(
                ErrorType.BAD_REQUEST,
                "PAYMENT_NOTIFICATION_AMOUNT_MISMATCH",
                "payment notification amount does not match"
        );
    }

    public static PaymentException alreadyClosed() {
        return new PaymentException(ErrorType.CONFLICT, "PAYMENT_ALREADY_CLOSED", "payment is already closed");
    }

    public static PaymentException manualConfirmationInvalid() {
        return new PaymentException(
                ErrorType.BUSINESS,
                "PAYMENT_MANUAL_CONFIRMATION_INVALID",
                "manual payment confirmation is invalid"
        );
    }

    public static PaymentException notPending() {
        return new PaymentException(ErrorType.CONFLICT, "PAYMENT_NOT_PENDING", "payment is not pending");
    }
}
