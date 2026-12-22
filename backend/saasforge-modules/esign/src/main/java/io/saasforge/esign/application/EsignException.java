package io.saasforge.esign.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class EsignException extends ApplicationException {

    public EsignException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    public EsignException(ErrorType errorType, String errorCode, String message, Throwable cause) {
        super(errorType, errorCode, message, cause);
    }

    public static EsignException flowNotFound() {
        return new EsignException(ErrorType.NOT_FOUND, "ESIGN_FLOW_NOT_FOUND", "esign flow not found");
    }

    public static EsignException invalidState() {
        return new EsignException(ErrorType.CONFLICT, "ESIGN_INVALID_STATE", "esign flow is in an invalid state");
    }

    public static EsignException idempotencyConflict() {
        return new EsignException(ErrorType.CONFLICT, "ESIGN_IDEMPOTENCY_CONFLICT", "esign idempotency conflict");
    }

    public static EsignException providerUnavailable() {
        return new EsignException(ErrorType.BUSINESS, "ESIGN_PROVIDER_UNAVAILABLE", "esign provider is unavailable");
    }

    public static EsignException providerResultUnknown() {
        return new EsignException(ErrorType.CONFLICT, "ESIGN_PROVIDER_RESULT_UNKNOWN", "esign provider result is unknown");
    }

    public static EsignException providerRejected() {
        return new EsignException(ErrorType.BUSINESS, "ESIGN_PROVIDER_REJECTED", "esign provider rejected the request");
    }

    public static EsignException providerRejected(String message) {
        return new EsignException(ErrorType.BUSINESS, "ESIGN_PROVIDER_REJECTED", message);
    }

    public static EsignException callbackInvalid() {
        return new EsignException(ErrorType.BAD_REQUEST, "ESIGN_CALLBACK_INVALID", "esign callback is invalid");
    }

    public static EsignException fileAccessDenied() {
        return new EsignException(ErrorType.FORBIDDEN, "ESIGN_FILE_ACCESS_DENIED", "esign file access is denied");
    }

    public static EsignException providerBindingNotFound() {
        return new EsignException(
                ErrorType.NOT_FOUND,
                "ESIGN_PROVIDER_BINDING_NOT_FOUND",
                "provider binding not found"
        );
    }

    public static EsignException providerBindingInvalid(String message) {
        return new EsignException(ErrorType.BAD_REQUEST, "ESIGN_PROVIDER_BINDING_INVALID", message);
    }

    public static EsignException providerBindingConflict(String message) {
        return new EsignException(ErrorType.CONFLICT, "ESIGN_PROVIDER_BINDING_CONFLICT", message);
    }
}
